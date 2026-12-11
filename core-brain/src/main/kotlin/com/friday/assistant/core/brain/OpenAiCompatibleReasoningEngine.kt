package com.friday.assistant.core.brain

import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.MessageRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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

data class OpenAiProviderPreset(
    val label: String,
    val baseUrl: String,
    val defaultModel: String,
)

/**
 * Universal OpenAI-compatible Chat Completions engine.
 * Works with OpenAI, OpenRouter, Groq, Together, LM Studio, and local Ollama servers on LAN.
 */
class OpenAiCompatibleReasoningEngine(
    private val apiKeyProvider: () -> String?,
    private val baseUrlProvider: () -> String,
    private val modelProvider: () -> String,
    private val httpClient: OkHttpClient = GeminiReasoningEngine.defaultHttpClient(),
    private val diagnostics: DiagnosticStore? = null,
) : ReasoningEngine {

    override val providerName: String = "OpenAI-Compatible API"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(request: ReasoningRequest): EngineResponse = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(baseUrlProvider())
        if (baseUrl.isEmpty()) {
            return@withContext EngineResponse.NotConfigured("OpenAI-compatible Base URL is empty.")
        }
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        val isLocalServer = isLocalAddress(baseUrl)
        if (apiKey.isEmpty() && !isLocalServer) {
            return@withContext EngineResponse.NotConfigured(
                "API key is not configured for $baseUrl. Add your key in Settings -> Voice & AI.",
            )
        }

        val model = modelProvider().trim().ifEmpty { "gpt-4o-mini" }
        val payload = buildPayload(request, model, includeTools = true)
        val first = postChatCompletions(baseUrl, apiKey, model, payload)

        // If a provider/model rejects `tools` (e.g. some OpenRouter / Ollama models), retry cleanly without tools
        if (first is HttpCallOutcome.HttpError && first.code == 400 &&
            (first.detail.contains("tool", ignoreCase = true) || first.detail.contains("function", ignoreCase = true))
        ) {
            diagnostics?.warn("OpenAiEngine", "Model '$model' rejected tools (${first.detail}); retrying without tools.")
            val fallbackPayload = buildPayload(request, model, includeTools = false)
            return@withContext postChatCompletions(baseUrl, apiKey, model, fallbackPayload).toEngineResponse(model, baseUrl)
        }

        first.toEngineResponse(model, baseUrl)
    }

    private sealed class HttpCallOutcome {
        data class Ok(val response: EngineResponse) : HttpCallOutcome()
        data class HttpError(val code: Int, val detail: String) : HttpCallOutcome()
        data class NetworkError(val message: String) : HttpCallOutcome()

        fun toEngineResponse(model: String, baseUrl: String): EngineResponse = when (this) {
            is Ok -> response
            is HttpError -> EngineResponse.Failure(
                when (code) {
                    401, 403 -> "API key rejected by $baseUrl (HTTP $code): $detail"
                    404 -> "Model or endpoint '$model' not found at $baseUrl (HTTP 404): $detail. Tap 'Fetch Models' in Settings."
                    429 -> "Rate limit or billing quota exceeded for '$model' (HTTP 429): $detail"
                    else -> "API error on '$model' (HTTP $code): $detail"
                },
            )
            is NetworkError -> EngineResponse.Failure("Network request failed: $message")
        }
    }

    private fun postChatCompletions(
        baseUrl: String,
        apiKey: String,
        model: String,
        payload: JsonObject,
    ): HttpCallOutcome {
        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        if (baseUrl.contains("openrouter.ai", ignoreCase = true)) {
            reqBuilder.header("HTTP-Referer", "https://github.com/Entheris/friday-android")
            reqBuilder.header("X-Title", "FRIDAY Android")
        }

        return runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    diagnostics?.error("OpenAiEngine", "POST $baseUrl/chat/completions ($model) -> HTTP ${resp.code}: $detail")
                    return@use HttpCallOutcome.HttpError(resp.code, detail)
                }
                HttpCallOutcome.Ok(parseResponse(body, model))
            }
        }.getOrElse { err ->
            val msg = err.message ?: err::class.simpleName ?: "unknown network error"
            diagnostics?.error("OpenAiEngine", "Network error ($model): $msg")
            HttpCallOutcome.NetworkError(msg)
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        listAvailableModels().map { models ->
            "Connected to ${normalizeBaseUrl(baseUrlProvider())} (${models.size} chat models listed)."
        }
    }

    override suspend fun listAvailableModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(baseUrlProvider())
        if (baseUrl.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Base URL is empty."))
        }
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        val reqBuilder = Request.Builder().url("$baseUrl/models").get()
        if (apiKey.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    diagnostics?.error("OpenAiEngine", "GET $baseUrl/models -> HTTP ${resp.code}: $detail")
                    throw IllegalStateException("Endpoint error (${resp.code}): $detail")
                }
                val root = json.parseToJsonElement(body).jsonObject
                val raw = root["data"]?.jsonArray.orEmpty().mapNotNull {
                    it.jsonObject["id"]?.jsonPrimitive?.contentOrNull
                }
                val filtered = raw.filter { id ->
                    val l = id.lowercase()
                    EXCLUDED_OPENAI_TOKENS.none { l.contains(it) }
                }.distinct()
                if (filtered.isNotEmpty()) filtered else raw.distinct()
            }
        }
    }

    private fun buildPayload(
        request: ReasoningRequest,
        model: String,
        includeTools: Boolean,
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("temperature", 0.5)
        put(
            "messages",
            buildJsonArray {
                add(
                    buildJsonObject {
                        put("role", "system")
                        put("content", request.systemPrompt)
                    },
                )
                request.history.takeLast(14).forEach { msg ->
                    if (!msg.isError && msg.content.isNotBlank() &&
                        (msg.role == MessageRole.USER || msg.role == MessageRole.ASSISTANT)
                    ) {
                        add(
                            buildJsonObject {
                                put("role", if (msg.role == MessageRole.USER) "user" else "assistant")
                                put("content", msg.content)
                            },
                        )
                    }
                }
                if (request.visualFrame == null) {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", request.userPrompt)
                        },
                    )
                } else {
                    val b64 = Base64.getEncoder().encodeToString(request.visualFrame.jpegBytes)
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "content",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("type", "text")
                                            put("text", request.userPrompt)
                                        },
                                    )
                                    add(
                                        buildJsonObject {
                                            put("type", "image_url")
                                            put(
                                                "image_url",
                                                buildJsonObject {
                                                    put("url", "data:image/jpeg;base64,$b64")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                }

                request.priorToolRounds.forEach { round ->
                    add(
                        buildJsonObject {
                            put("role", "assistant")
                            put("content", "")
                            put(
                                "tool_calls",
                                buildJsonArray {
                                    round.calls.forEach { call ->
                                        val argJson = buildJsonObject {
                                            call.arguments.forEach { (k, v) -> put(k, v) }
                                        }.toString()
                                        add(
                                            buildJsonObject {
                                                put("id", call.id)
                                                put("type", "function")
                                                put(
                                                    "function",
                                                    buildJsonObject {
                                                        put("name", call.name)
                                                        put("arguments", argJson)
                                                    },
                                                )
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                    round.outcomes.forEach { outcome ->
                        add(
                            buildJsonObject {
                                put("role", "tool")
                                put("tool_call_id", outcome.callId)
                                put("content", outcome.outputText)
                            },
                        )
                    }
                }
            },
        )

        if (includeTools) {
            val tools = request.toolRegistry.toOpenAiTools(request.policyContext)
            if (tools.isNotEmpty()) {
                put("tools", tools)
                put("tool_choice", "auto")
            }
        }
    }

    private fun parseResponse(rawBody: String, model: String): EngineResponse {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?: return EngineResponse.Failure("Provider returned no choices.")
        val message = choice["message"]?.jsonObject
            ?: return EngineResponse.Failure("Provider choice missing message object.")

        val toolCallsArr = message["tool_calls"]?.jsonArray
        if (!toolCallsArr.isNullOrEmpty()) {
            val calls = toolCallsArr.mapNotNull { el ->
                val obj = el.jsonObject
                val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString()
                val fn = obj["function"]?.jsonObject ?: return@mapNotNull null
                val name = fn["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val rawArgs = fn["arguments"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val parsedArgs = runCatching {
                    json.parseToJsonElement(rawArgs).jsonObject.mapValues { (_, v) -> jsonElementToString(v) }
                }.getOrDefault(emptyMap())
                ToolCallRequest(id = id, name = name, arguments = parsedArgs)
            }
            if (calls.isNotEmpty()) {
                return EngineResponse.ToolCalls(
                    calls = calls,
                    interimText = message["content"]?.jsonPrimitive?.contentOrNull,
                    modelUsed = "openai-compat/$model",
                )
            }
        }

        val content = message["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (content.isEmpty()) {
            return EngineResponse.Failure("Provider returned an empty message.")
        }
        return EngineResponse.FinalText(text = content, modelUsed = "openai-compat/$model")
    }

    private fun extractErrorMessage(body: String): String? = runCatching {
        val obj = json.parseToJsonElement(body).jsonObject
        obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
            ?: obj["message"]?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun jsonElementToString(element: JsonElement): String =
        if (element is JsonPrimitive) element.content else element.toString()

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val EXCLUDED_OPENAI_TOKENS = listOf(
            "whisper", "tts", "dall-e", "embedding", "moderation", "babbage", "davinci", "audio", "realtime", "sora",
        )

        val PROVIDER_PRESETS = listOf(
            OpenAiProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
            OpenAiProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "google/gemini-2.5-flash"),
            OpenAiProviderPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
            OpenAiProviderPreset("Local Ollama", "http://192.168.1.10:11434/v1", "llama3.2"),
        )

        fun normalizeBaseUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            return if (trimmed.equals("https://api.openai.com", ignoreCase = true) ||
                trimmed.equals("https://openrouter.ai/api", ignoreCase = true)
            ) {
                "$trimmed/v1"
            } else {
                trimmed
            }
        }

        fun isLocalAddress(url: String): Boolean =
            url.contains("127.0.0.1") ||
                url.contains("localhost") ||
                url.contains("192.168.") ||
                url.contains("10.")
    }
}
