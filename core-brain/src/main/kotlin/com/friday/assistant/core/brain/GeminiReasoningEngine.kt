package com.friday.assistant.core.brain

import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Primary multimodal + function-calling engine using the Gemini REST API directly over HTTPS.
 * Works on any Android phone (API 26+) with zero Google Play Services dependency.
 *
 * Production hardening:
 * - Omits empty `parameters` on parameterless tools (avoids HTTP 400 INVALID_ARGUMENT).
 * - Preserves exact raw `model` parts & `thoughtSignature` across multi-step tool rounds (Gemini 3/4 requirement).
 * - Sanitizes history to drop error bubbles and enforce strict `user` <-> `model` turn alternation.
 * - Filters `listAvailableModels()` to fast, reliable chat/tool-compatible Gemini models (Flash prioritized).
 * - Automatic multi-model failover on HTTP 404 (not found), 503 (high demand), 429 (quota), and timeouts.
 */
class GeminiReasoningEngine(
    private val apiKeyProvider: () -> String?,
    private val modelProvider: () -> String,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val diagnostics: DiagnosticStore? = null,
    private val onModelAutoSelected: ((String) -> Unit)? = null,
) : ReasoningEngine {

    override val providerName: String = "Gemini API"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedLiveModels: List<String> = emptyList()

    private val modelsRejectingThinkingConfig = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<String, Boolean>(),
    )

    override suspend fun generate(request: ReasoningRequest): EngineResponse = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext EngineResponse.NotConfigured(
                "Gemini API key is not configured yet. Add your key in Settings -> Voice & AI.",
            )
        }

        val initialModel = modelProvider().trim().ifEmpty { DEFAULT_MODEL }.removePrefix("models/")
        val baseReadTimeout = if (request.audioClip != null || request.visualFrame != null) 38L else 24L
        val firstAttempt = executeGenerate(
            apiKey = apiKey,
            model = initialModel,
            request = request,
            includeTools = true,
            readTimeoutSec = baseReadTimeout,
        )

        if (firstAttempt is AttemptResult.Parsed) {
            return@withContext firstAttempt.response
        }

        // If a model rejects `thinkingConfig`, remember it and retry cleanly without it before any failover
        if (firstAttempt is AttemptResult.HttpError && firstAttempt.code == 400 &&
            (firstAttempt.detail.contains("thinkingConfig", ignoreCase = true) ||
                firstAttempt.detail.contains("thinkingBudget", ignoreCase = true) ||
                firstAttempt.detail.contains("thinking_config", ignoreCase = true))
        ) {
            modelsRejectingThinkingConfig.add(initialModel.lowercase())
            diagnostics?.warn("GeminiEngine", "Model '$initialModel' rejected thinkingConfig; retrying cleanly without it.")
            val retryNoThink = executeGenerate(
                apiKey = apiKey,
                model = initialModel,
                request = request,
                includeTools = true,
                includeThinkingBudget = false,
                readTimeoutSec = 24L,
            )
            if (retryNoThink is AttemptResult.Parsed) {
                return@withContext retryNoThink.response
            }
        }

        // If a specialized/Gemma model rejects `system_instruction` or `tools` (HTTP 400), retry in plain chat mode
        if (firstAttempt is AttemptResult.HttpError && firstAttempt.code == 400 &&
            (firstAttempt.detail.contains("Developer instruction is not enabled", ignoreCase = true) ||
                firstAttempt.detail.contains("Function calling is not enabled", ignoreCase = true) ||
                firstAttempt.detail.contains("Tool use", ignoreCase = true))
        ) {
            diagnostics?.warn("GeminiEngine", "Model '$initialModel' rejected tools/system_instruction; retrying in plain chat mode.")
            val plainRetry = executeGenerate(
                apiKey = apiKey,
                model = initialModel,
                request = request,
                includeTools = false,
                inlineSystemPrompt = true,
                readTimeoutSec = 30L,
            )
            return@withContext plainRetry.toEngineResponse(initialModel)
        }

        // Auto-failover on transient overload (503), rate limit (429), missing model (404), or timeout!
        val shouldFailover = when (firstAttempt) {
            is AttemptResult.HttpError -> firstAttempt.code in setOf(404, 429, 500, 503, 504)
            is AttemptResult.NetworkError -> firstAttempt.isTimeout
            is AttemptResult.Parsed -> false
        }

        if (shouldFailover) {
            val reasonLabel = when (firstAttempt) {
                is AttemptResult.HttpError -> "HTTP ${firstAttempt.code}"
                is AttemptResult.NetworkError -> "timeout"
                else -> "error"
            }
            diagnostics?.warn("GeminiEngine", "Model '$initialModel' hit $reasonLabel; attempting automatic Flash failover...")

            val liveModels = cachedLiveModels.ifEmpty { listAvailableModels().getOrDefault(emptyList()) }
            val fallbackCandidates = buildFallbackChain(initialModel, liveModels)

            for (candidate in fallbackCandidates.take(3)) {
                diagnostics?.info("GeminiEngine", "Failover attempt -> $candidate")
                val attempt = executeGenerate(
                    apiKey = apiKey,
                    model = candidate,
                    request = request,
                    includeTools = true,
                    readTimeoutSec = maxOf(28L, baseReadTimeout),
                )
                if (attempt is AttemptResult.Parsed) {
                    // Persist automatically if the prior model was permanently 404 or timed out on a legacy/overloaded default
                    if (firstAttempt is AttemptResult.HttpError && firstAttempt.code == 404) {
                        onModelAutoSelected?.invoke(candidate)
                    }
                    diagnostics?.info("GeminiEngine", "Failover succeeded on '$candidate'")
                    return@withContext attempt.response
                }
            }
        }

        firstAttempt.toEngineResponse(initialModel)
    }

    /**
     * Ultra-fast tool-free audio transcription for Owner Voice Lock commands.
     * Turns a compact WAV clip into plain spoken text in ~1-2s so FRIDAY can display the
     * user's actual spoken words, execute LocalIntentParser fast-paths (Spotify/timers/notes),
     * and avoid re-uploading large WAV bytes across multi-step tool rounds.
     */
    suspend fun transcribeAudio(
        wavBytes: ByteArray,
        mimeType: String = "audio/wav",
    ): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key is not configured."))
        }
        if (wavBytes.size < 44) {
            return@withContext Result.failure(IllegalArgumentException("Audio clip is empty."))
        }

        val initialModel = modelProvider().trim().ifEmpty { DEFAULT_MODEL }.removePrefix("models/")
        val b64Audio = Base64.getEncoder().encodeToString(wavBytes)

        fun executeTranscribe(model: String, includeThinkingZero: Boolean): AttemptResult {
            val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$model:generateContent"
            val payload = buildJsonObject {
                put(
                    "contents",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put(
                                    "parts",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "text",
                                                    "Transcribe the spoken voice command in this audio verbatim into plain text (may be English, Filipino/Tagalog, or Taglish). Output ONLY the exact spoken words with normal punctuation — no quotes, no speaker labels, no commentary. If there is no intelligible human speech, output exactly: [UNINTELLIGIBLE]",
                                                )
                                            },
                                        )
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "inline_data",
                                                    buildJsonObject {
                                                        put("mime_type", mimeType)
                                                        put("data", b64Audio)
                                                    },
                                                )
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
                put(
                    "generationConfig",
                    buildJsonObject {
                        put("temperature", 0.0)
                        put("maxOutputTokens", 180)
                        if (includeThinkingZero && supportsLowLatencyThinkingBudget(model)) {
                            put(
                                "thinkingConfig",
                                buildJsonObject {
                                    put("thinkingBudget", 0)
                                },
                            )
                        }
                    },
                )
            }

            val httpReq = Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val callClient = httpClient.newBuilder()
                .readTimeout(12L, TimeUnit.SECONDS)
                .writeTimeout(10L, TimeUnit.SECONDS)
                .build()

            return runCatching {
                callClient.newCall(httpReq).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                        diagnostics?.warn("GeminiEngine", "ASR POST $model -> HTTP ${resp.code}: $detail")
                        return@use AttemptResult.HttpError(resp.code, detail)
                    }
                    AttemptResult.Parsed(parseGenerateResponse(body, model))
                }
            }.getOrElse { err ->
                val msg = err.message ?: err::class.simpleName ?: "unknown network error"
                val isTimeout = err is SocketTimeoutException || err is InterruptedIOException || msg.contains("timeout", ignoreCase = true)
                diagnostics?.warn("GeminiEngine", "ASR network failure on $model: $msg")
                AttemptResult.NetworkError(msg, isTimeout)
            }
        }

        fun extractTranscript(res: AttemptResult.Parsed): Result<String>? {
            val raw = (res.response as? EngineResponse.FinalText)?.text?.trim().orEmpty()
            if (raw.isEmpty() || raw.equals("[UNINTELLIGIBLE]", ignoreCase = true)) {
                return Result.success("")
            }
            val cleaned = raw.trim().trim('"', '\'').replace(Regex("""\s+"""), " ")
            return Result.success(cleaned)
        }

        val first = executeTranscribe(initialModel, includeThinkingZero = true)
        if (first is AttemptResult.Parsed) {
            extractTranscript(first)?.let { return@withContext it }
        }
        if (first is AttemptResult.HttpError && first.code == 400 &&
            (first.detail.contains("thinkingConfig", ignoreCase = true) ||
                first.detail.contains("thinkingBudget", ignoreCase = true))
        ) {
            val retry = executeTranscribe(initialModel, includeThinkingZero = false)
            if (retry is AttemptResult.Parsed) {
                extractTranscript(retry)?.let { return@withContext it }
            }
        }

        // Instant single Flash failover for ASR (bounded strictly so voice never hangs for minutes)
        val candidates = buildFallbackChain(initialModel, cachedLiveModels)
        for (candidate in candidates.take(1)) {
            val attempt = executeTranscribe(candidate, includeThinkingZero = true)
            if (attempt is AttemptResult.Parsed) {
                diagnostics?.info("GeminiEngine", "ASR failover succeeded on '$candidate'")
                extractTranscript(attempt)?.let { return@withContext it }
            }
        }

        val errMsg = when (val resp = first.toEngineResponse(initialModel)) {
            is EngineResponse.Failure -> resp.errorMessage
            else -> "Audio transcription failed."
        }
        Result.failure(IllegalStateException(errMsg))
    }

    private fun buildFallbackChain(failedModel: String, liveModels: List<String>): List<String> {
        val source = if (liveModels.isNotEmpty()) liveModels else PRESET_MODELS
        val pool = source
            .map { it.removePrefix("models/").trim() }
            .filter { it.isNotEmpty() && !it.equals(failedModel, ignoreCase = true) }
            .distinct()
        return pool.sortedByDescending { scoreModelPriority(it) }
    }

    private sealed class AttemptResult {
        data class Parsed(val response: EngineResponse) : AttemptResult()
        data class HttpError(val code: Int, val detail: String) : AttemptResult()
        data class NetworkError(val message: String, val isTimeout: Boolean) : AttemptResult()

        fun toEngineResponse(model: String): EngineResponse = when (this) {
            is Parsed -> response
            is HttpError -> EngineResponse.Failure(formatFriendlyError(code, model, detail))
            is NetworkError -> EngineResponse.Failure("Network request to Gemini ($model) failed: $message")
        }

        private fun formatFriendlyError(code: Int, model: String, detail: String): String = when (code) {
            401, 403 -> "Gemini API key rejected (HTTP $code): $detail. Verify your Google AI Studio API key in Settings."
            404 -> "Model '$model' is not available for your API key (HTTP 404): $detail. Tap 'Fetch Models' in Settings."
            429 -> "Gemini rate limit or free-tier quota exceeded (HTTP 429): $detail. Try again shortly or switch to a Flash-Lite model."
            503 -> "Gemini servers are temporarily overloaded on '$model' (HTTP 503): $detail. Automatic fallback was also busy—try again in a moment."
            else -> "Gemini API error on '$model' (HTTP $code): $detail"
        }
    }

    private fun executeGenerate(
        apiKey: String,
        model: String,
        request: ReasoningRequest,
        includeTools: Boolean,
        inlineSystemPrompt: Boolean = false,
        includeThinkingBudget: Boolean = true,
        readTimeoutSec: Long = 30L,
    ): AttemptResult {
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$model:generateContent"
        val payload = buildRequestPayload(
            request = request,
            model = model,
            includeTools = includeTools,
            inlineSystemPrompt = inlineSystemPrompt,
            includeThinkingBudget = includeThinkingBudget,
        )

        val httpReq = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val callClient = httpClient.newBuilder()
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .build()

        return runCatching {
            callClient.newCall(httpReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    diagnostics?.error("GeminiEngine", "POST $model -> HTTP ${resp.code}: $detail")
                    return@use AttemptResult.HttpError(resp.code, detail)
                }
                AttemptResult.Parsed(parseGenerateResponse(body, model))
            }
        }.getOrElse { err ->
            val msg = err.message ?: err::class.simpleName ?: "unknown network error"
            val isTimeout = err is SocketTimeoutException || err is InterruptedIOException || msg.contains("timeout", ignoreCase = true)
            diagnostics?.error("GeminiEngine", "Network failure on $model: $msg")
            AttemptResult.NetworkError(msg, isTimeout)
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key saved."))
        }
        val modelsResult = listAvailableModels()
        modelsResult.map { models ->
            val current = modelProvider().trim().ifEmpty { DEFAULT_MODEL }.removePrefix("models/")
            val matched = models.any { it.equals(current, ignoreCase = true) }
            if (matched) {
                "Connected to Gemini API (${models.size} chat models available; '$current' verified)."
            } else if (models.isNotEmpty()) {
                onModelAutoSelected?.invoke(models.first())
                "Connected (${models.size} models). Switched to '${models.first()}'."
            } else {
                "Connected to Gemini API, but no compatible generateContent chat models were returned for this key."
            }
        }
    }

    override suspend fun listAvailableModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key saved."))
        }
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models?pageSize=100"
        val req = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey)
            .get()
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    diagnostics?.error("GeminiEngine", "GET /v1beta/models -> HTTP ${resp.code}: $detail")
                    throw IllegalStateException("Gemini API (${resp.code}): $detail")
                }
                val root = json.parseToJsonElement(body).jsonObject
                val rawModels = root["models"]?.jsonArray.orEmpty().mapNotNull { item ->
                    val obj = item.jsonObject
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")
                    if (name != null && methods.contains("generateContent")) name else null
                }
                val filtered = filterAndRankChatModels(rawModels)
                cachedLiveModels = filtered
                diagnostics?.info(
                    "GeminiEngine",
                    "Fetched ${rawModels.size} models -> ${filtered.size} chat models: ${filtered.take(8).joinToString()}",
                )
                filtered
            }
        }
    }

    private fun buildRequestPayload(
        request: ReasoningRequest,
        model: String,
        includeTools: Boolean,
        inlineSystemPrompt: Boolean,
        includeThinkingBudget: Boolean,
    ): JsonObject = buildJsonObject {
        if (!inlineSystemPrompt && request.systemPrompt.isNotBlank()) {
            put(
                "system_instruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(buildJsonObject { put("text", request.systemPrompt) })
                        },
                    )
                },
            )
        }

        val cleanTurns = normalizeAlternatingHistory(request.history.takeLast(10))

        put(
            "contents",
            buildJsonArray {
                cleanTurns.forEach { (role, text) ->
                    add(
                        buildJsonObject {
                            put("role", role)
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", text) })
                                },
                            )
                        },
                    )
                }

                val userTurnText = if (inlineSystemPrompt && request.systemPrompt.isNotBlank()) {
                    "[System instructions]\n${request.systemPrompt}\n\n[User]\n${request.userPrompt}"
                } else {
                    request.userPrompt
                }
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "parts",
                            buildJsonArray {
                                add(buildJsonObject { put("text", userTurnText) })
                                request.audioClip?.let { clip ->
                                    val b64Audio = Base64.getEncoder().encodeToString(clip.wavBytes)
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inline_data",
                                                buildJsonObject {
                                                    put("mime_type", clip.mimeType)
                                                    put("data", b64Audio)
                                                },
                                            )
                                        },
                                    )
                                }
                                request.visualFrame?.let { frame ->
                                    val b64 = Base64.getEncoder().encodeToString(frame.jpegBytes)
                                    add(
                                        buildJsonObject {
                                            put(
                                                "inline_data",
                                                buildJsonObject {
                                                    put("mime_type", "image/jpeg")
                                                    put("data", b64)
                                                },
                                            )
                                        },
                                    )
                                }
                            },
                        )
                    },
                )

                request.priorToolRounds.forEach { round ->
                    val modelParts: JsonArray = round.rawModelPartsJson?.let { raw ->
                        runCatching { json.parseToJsonElement(raw).jsonArray }.getOrNull()
                    } ?: buildJsonArray {
                        round.calls.forEach { call ->
                            add(
                                buildJsonObject {
                                    put(
                                        "functionCall",
                                        buildJsonObject {
                                            put("name", call.name)
                                            put(
                                                "args",
                                                buildJsonObject {
                                                    call.arguments.forEach { (k, v) -> put(k, v) }
                                                },
                                            )
                                        },
                                    )
                                    call.thoughtSignature?.let { sig -> put("thoughtSignature", sig) }
                                },
                            )
                        }
                    }

                    add(
                        buildJsonObject {
                            put("role", "model")
                            put("parts", modelParts)
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    round.outcomes.forEach { outcome ->
                                        add(
                                            buildJsonObject {
                                                put(
                                                    "functionResponse",
                                                    buildJsonObject {
                                                        put("name", outcome.toolName)
                                                        put(
                                                            "response",
                                                            buildJsonObject {
                                                                put("status", if (outcome.isError) "error" else "ok")
                                                                put("result", outcome.outputText)
                                                            },
                                                        )
                                                    },
                                                )
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                }
            },
        )

        if (includeTools) {
            val declarations = request.toolRegistry.toGeminiFunctionDeclarations(request.policyContext)
            if (declarations.isNotEmpty()) {
                put(
                    "tools",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("function_declarations", declarations)
                            },
                        )
                    },
                )
            }
        }

        put(
            "generationConfig",
            buildJsonObject {
                put("temperature", 0.35)
                put("maxOutputTokens", 1024)
                if (includeThinkingBudget && supportsLowLatencyThinkingBudget(model)) {
                    // Zero hidden thought latency on fast single-shot/tool-selection turns; compact 128-token budget
                    // on multi-step tool synthesis turns so factual accuracy stays razor-sharp with ~40% faster replies.
                    val budget = if (request.priorToolRounds.isNotEmpty()) 128 else 0
                    put(
                        "thinkingConfig",
                        buildJsonObject {
                            put("thinkingBudget", budget)
                        },
                    )
                }
            },
        )
    }

    private fun supportsLowLatencyThinkingBudget(model: String): Boolean {
        val m = model.lowercase()
        if (m in modelsRejectingThinkingConfig) return false
        return m.startsWith("gemini-2.5-flash") || m.startsWith("gemini-3.5-flash")
    }

    private fun parseGenerateResponse(rawBody: String, model: String): EngineResponse {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val candidates = root["candidates"]?.jsonArray
        if (candidates.isNullOrEmpty()) {
            val blockReason = root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
            return EngineResponse.Failure(
                if (blockReason != null) "Gemini blocked the request ($blockReason)." else "Gemini returned no candidates.",
            )
        }
        val contentObj = candidates[0].jsonObject["content"]?.jsonObject
        val parts = contentObj?.get("parts")?.jsonArray.orEmpty()
        val textPieces = mutableListOf<String>()
        val calls = mutableListOf<ToolCallRequest>()

        parts.forEach { partEl ->
            val part = partEl.jsonObject
            val isThoughtPart = part["thought"]?.jsonPrimitive?.contentOrNull == "true"
            if (!isThoughtPart) {
                part["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                    textPieces.add(it)
                }
            }
            part["functionCall"]?.jsonObject?.let { fc ->
                val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val argsObj = fc["args"]?.jsonObject
                val argsMap = buildMap {
                    argsObj?.forEach { (k, v) ->
                        put(k, jsonElementToString(v))
                    }
                }
                val sig = part["thoughtSignature"]?.jsonPrimitive?.contentOrNull
                    ?: part["thought_signature"]?.jsonPrimitive?.contentOrNull
                if (name.isNotEmpty()) {
                    calls.add(
                        ToolCallRequest(
                            id = UUID.randomUUID().toString(),
                            name = name,
                            arguments = argsMap,
                            thoughtSignature = sig,
                        ),
                    )
                }
            }
        }

        if (calls.isNotEmpty()) {
            return EngineResponse.ToolCalls(
                calls = calls,
                interimText = textPieces.joinToString("\n").takeIf { it.isNotBlank() },
                modelUsed = "gemini/$model",
                rawModelPartsJson = parts.toString(),
            )
        }

        val finalText = textPieces.joinToString("\n").trim()
        if (finalText.isEmpty()) {
            val finishReason = candidates[0].jsonObject["finishReason"]?.jsonPrimitive?.contentOrNull
            return EngineResponse.Failure(
                if (finishReason != null) "Gemini returned an empty response (finishReason=$finishReason)." else "Gemini returned an empty response.",
            )
        }
        return EngineResponse.FinalText(text = finalText, modelUsed = "gemini/$model")
    }

    private fun extractErrorMessage(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun jsonElementToString(element: JsonElement): String = when (element) {
        is JsonPrimitive -> element.content
        is JsonArray, is JsonObject -> element.toString()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        val PRESET_MODELS = listOf(
            "gemini-2.5-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.5-flash",
            "gemini-3.8-flash",
            "gemini-3.1-flash-lite",
            "gemini-4-hydrogen",
            "gemini-2.5-pro",
        )
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val excludedModelTokens = listOf(
            "embedding", "imagen", "veo", "aqa", "tts", "-image", "image-", "-live",
            "computer-use", "robotics", "gemma", "learnlm", "vision", "audio", "translate",
            "gemini-1.0", "gemini-1.5", "gemini-2.5-flash-lite", "gemini-pro-vision", "exp-03", "exp-08", "deep-research",
        )

        /**
         * Filters raw `/v1beta/models` results down to genuine chat + tool-calling Gemini models,
         * prioritizing fast, high-availability Flash models for responsive assistant UX.
         */
        fun filterAndRankChatModels(rawModels: List<String>): List<String> {
            val filtered = rawModels
                .map { it.removePrefix("models/").trim() }
                .filter { name ->
                    val l = name.lowercase()
                    l.startsWith("gemini-") && excludedModelTokens.none { l.contains(it) }
                }
                .distinct()

            if (filtered.isEmpty()) {
                return rawModels.map { it.removePrefix("models/").trim() }.distinct()
            }

            return filtered.sortedByDescending { name -> scoreModelPriority(name) }
        }

        private fun scoreModelPriority(name: String): Int {
            val l = name.lowercase()
            var score = 0
            // Strongly prefer stable Flash / Flash-Lite for snappy, reliable pocket-assistant latency
            if (l.contains("flash")) score += 220
            if (l.contains("flash-lite")) score += 10
            if (l.contains("hydrogen")) score += 160
            if (l.contains("pro") || l.contains("neon") || l.contains("carbon") || l.contains("argon")) score += 110

            if (l.startsWith("gemini-3")) score += 120
            else if (l.startsWith("gemini-2.5")) score += 115
            else if (l.startsWith("gemini-4")) score += 100
            else if (l.startsWith("gemini-2.0")) score += 70

            if (!l.contains("preview") && !l.contains("exp") && !l.contains("-00") && !l.contains("-latest")) score += 35
            return score
        }

        fun normalizeAlternatingHistory(messages: List<com.friday.assistant.core.common.ChatMessage>): List<Pair<String, String>> {
            val merged = mutableListOf<Pair<String, String>>()
            for (msg in messages) {
                if (msg.isError || msg.content.isBlank()) continue
                val role = when (msg.role) {
                    MessageRole.USER -> "user"
                    MessageRole.ASSISTANT -> "model"
                    else -> continue
                }
                if (merged.isEmpty() && role != "user") continue
                if (merged.isNotEmpty() && merged.last().first == role) {
                    val prev = merged.removeAt(merged.lastIndex)
                    merged.add(role to "${prev.second}\n${msg.content}")
                } else {
                    merged.add(role to msg.content)
                }
            }
            if (merged.isNotEmpty() && merged.last().first == "user") {
                merged.removeAt(merged.lastIndex)
            }
            return merged
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }
}
