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
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Primary multimodal + function-calling engine using the Gemini REST API directly over HTTPS.
 * Works on any Android phone (API 26+) with zero Google Play Services dependency.
 *
 * Hardened against common Gemini REST API failures:
 * - Omits empty `parameters` on parameterless tools (avoids HTTP 400 INVALID_ARGUMENT).
 * - Preserves exact raw `model` parts & `thoughtSignature` across multi-step tool rounds (Gemini 3/4 requirement).
 * - Sanitizes history to drop error bubbles and enforce strict `user` <-> `model` turn alternation.
 * - Filters `listAvailableModels()` to chat/tool-compatible Gemini models ranked newest-first.
 * - Auto-falls back to an available chat model on HTTP 404 NOT_FOUND and persists/reports the working model.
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

    override suspend fun generate(request: ReasoningRequest): EngineResponse = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext EngineResponse.NotConfigured(
                "Gemini API key is not configured yet. Add your key in Settings -> Voice & AI.",
            )
        }

        val initialModel = modelProvider().trim().ifEmpty { DEFAULT_MODEL }.removePrefix("models/")
        val firstAttempt = executeGenerate(apiKey, initialModel, request, includeTools = true)

        // If the chosen model returns 404 NOT_FOUND, discover what models this exact API key supports and retry cleanly
        if (firstAttempt is AttemptResult.HttpError && firstAttempt.code == 404) {
            diagnostics?.warn("GeminiEngine", "Model '$initialModel' returned 404; discovering available models for fallback...")
            val available = listAvailableModels().getOrDefault(emptyList())
            val fallback = available.firstOrNull { !it.equals(initialModel, ignoreCase = true) }
            if (fallback != null) {
                diagnostics?.info("GeminiEngine", "Auto-switching unavailable model '$initialModel' -> '$fallback'")
                onModelAutoSelected?.invoke(fallback)
                val retry = executeGenerate(apiKey, fallback, request, includeTools = true)
                return@withContext retry.toEngineResponse(fallback)
            }
        }

        // If a Gemma or specialized model rejects `system_instruction` or `tools` (HTTP 400), retry cleanly without tools/system_instruction
        if (firstAttempt is AttemptResult.HttpError && firstAttempt.code == 400 &&
            (firstAttempt.detail.contains("Developer instruction is not enabled", ignoreCase = true) ||
                firstAttempt.detail.contains("Function calling is not enabled", ignoreCase = true) ||
                firstAttempt.detail.contains("Tool use", ignoreCase = true))
        ) {
            diagnostics?.warn("GeminiEngine", "Model '$initialModel' rejected tools/system_instruction (${firstAttempt.detail}); retrying in plain chat mode.")
            val plainRetry = executeGenerate(apiKey, initialModel, request, includeTools = false, inlineSystemPrompt = true)
            return@withContext plainRetry.toEngineResponse(initialModel)
        }

        firstAttempt.toEngineResponse(initialModel)
    }

    private sealed class AttemptResult {
        data class Parsed(val response: EngineResponse) : AttemptResult()
        data class HttpError(val code: Int, val detail: String) : AttemptResult()
        data class NetworkError(val message: String) : AttemptResult()

        fun toEngineResponse(model: String): EngineResponse = when (this) {
            is Parsed -> response
            is HttpError -> EngineResponse.Failure(formatFriendlyError(code, model, detail))
            is NetworkError -> EngineResponse.Failure("Network request to Gemini failed: $message")
        }

        private fun formatFriendlyError(code: Int, model: String, detail: String): String = when (code) {
            401, 403 -> "Gemini API key rejected (HTTP $code): $detail. Verify your Google AI Studio API key in Settings."
            404 -> "Model '$model' is not available for your API key (HTTP 404): $detail. Tap 'Fetch Models' in Settings to pick an active model."
            429 -> "Gemini rate limit or free-tier quota exceeded on '$model' (HTTP 429): $detail. Wait a moment or switch to a lighter Flash model in Settings."
            else -> "Gemini API error on '$model' (HTTP $code): $detail"
        }
    }

    private fun executeGenerate(
        apiKey: String,
        model: String,
        request: ReasoningRequest,
        includeTools: Boolean,
        inlineSystemPrompt: Boolean = false,
    ): AttemptResult {
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$model:generateContent"
        val payload = buildRequestPayload(request, includeTools = includeTools, inlineSystemPrompt = inlineSystemPrompt)

        val httpReq = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return runCatching {
            httpClient.newCall(httpReq).execute().use { resp ->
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
            diagnostics?.error("GeminiEngine", "Network failure on $model: $msg")
            AttemptResult.NetworkError(msg)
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
                "Connected (${models.size} models). '$current' wasn't listed for your key, so switched to '${models.first()}'."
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
                diagnostics?.info("GeminiEngine", "Fetched ${rawModels.size} generateContent models -> ${filtered.size} compatible chat models")
                filtered
            }
        }
    }

    private fun buildRequestPayload(
        request: ReasoningRequest,
        includeTools: Boolean,
        inlineSystemPrompt: Boolean,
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

        // Normalize history: skip errors & blanks, enforce strict user <-> model alternation, never end with `user`
        val cleanTurns = normalizeAlternatingHistory(request.history.takeLast(14))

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

                // Current user turn (+ optional verified owner audio clip & visual frame)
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

                // Prior tool call & response rounds in this turn (preserving exact model parts + thoughtSignature!)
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
                put("temperature", 0.5)
                put("maxOutputTokens", 1024)
            },
        )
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
        const val DEFAULT_MODEL = "gemini-3.8-flash"
        val PRESET_MODELS = listOf(
            "gemini-3.8-flash",
            "gemini-4-hydrogen",
            "gemini-3.1-flash-lite",
            "gemini-4-neon",
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
        )
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val excludedModelTokens = listOf(
            "embedding", "imagen", "veo", "aqa", "tts", "-image", "image-", "-live",
            "computer-use", "robotics", "gemma", "learnlm", "vision", "audio", "translate",
            "gemini-1.0", "gemini-1.5", "gemini-pro-vision", "exp-03", "exp-08",
        )

        /**
         * Filters raw `/v1beta/models` results down to genuine chat + tool-calling Gemini models,
         * ranked newest & fastest-default first.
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
                // Fallback if a custom proxy uses non-standard names
                return rawModels.map { it.removePrefix("models/").trim() }.distinct()
            }

            return filtered.sortedByDescending { name -> scoreModelPriority(name) }
        }

        private fun scoreModelPriority(name: String): Int {
            val l = name.lowercase()
            var score = 0
            if (l.startsWith("gemini-4")) score += 400
            else if (l.startsWith("gemini-3")) score += 350
            else if (l.startsWith("gemini-2.5")) score += 250
            else if (l.startsWith("gemini-2.0")) score += 150

            if (l.contains("flash") || l.contains("hydrogen")) score += 45
            if (l.contains("lite")) score += 15
            if (l.contains("pro") || l.contains("neon") || l.contains("carbon") || l.contains("argon")) score += 30
            if (!l.contains("preview") && !l.contains("exp") && !l.contains("-00")) score += 25
            return score
        }

        /**
         * Produces strictly alternating `user` -> `model` history pairs (skipping error messages),
         * guaranteeing the last item is `model` (or empty) right before appending the new `user` turn.
         */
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
            // Drop trailing dangling `user` message so the current user turn never collides
            if (merged.isNotEmpty() && merged.last().first == "user") {
                merged.removeAt(merged.lastIndex)
            }
            return merged
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
