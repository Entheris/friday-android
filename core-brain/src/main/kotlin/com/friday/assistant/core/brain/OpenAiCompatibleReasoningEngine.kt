package com.friday.assistant.core.brain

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

/**
 * Universal OpenAI-compatible Chat Completions engine.
 * Works with OpenAI, OpenRouter, Groq, Together, LM Studio, and local Ollama servers on LAN.
 */
class OpenAiCompatibleReasoningEngine(
    private val apiKeyProvider: () -> String?,
    private val baseUrlProvider: () -> String,
    private val modelProvider: () -> String,
    private val httpClient: OkHttpClient = GeminiReasoningEngine.defaultHttpClient(),
) : ReasoningEngine {

    override val providerName: String = "OpenAI-Compatible API"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(request: ReasoningRequest): EngineResponse = withContext(Dispatchers.IO) {
        val baseUrl = baseUrlProvider().trim().trimEnd('/')
        if (baseUrl.isEmpty()) {
            return@withContext EngineResponse.NotConfigured("OpenAI-compatible Base URL is empty.")
        }
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        val isLocalServer = baseUrl.contains("127.0.0.1") ||
            baseUrl.contains("localhost") ||
            baseUrl.contains("192.168.") ||
            baseUrl.contains("10.")
        if (apiKey.isEmpty() && !isLocalServer) {
            return@withContext EngineResponse.NotConfigured(
                "API key is not configured for $baseUrl. Add your key in Settings -> AI Provider.",
            )
        }

        val model = modelProvider().trim().ifEmpty { "gpt-4o-mini" }
        val payload = buildPayload(request, model)
        val reqBuilder = Request.Builder()
            .url("$baseUrl/chat/completions")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotEmpty()) {
            reqBuilder.header("Authorization", "Bearer $apiKey")
        }

        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    return@use EngineResponse.Failure("OpenAI-compatible API error (${resp.code}): $detail")
                }
                parseResponse(body, model)
            }
        }.getOrElse { err ->
            EngineResponse.Failure("Network request failed: ${err.message ?: err::class.simpleName}")
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        listAvailableModels().map { models ->
            "Connected to ${baseUrlProvider().trim()} (${models.size} models listed)."
        }
    }

    override suspend fun listAvailableModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        val baseUrl = baseUrlProvider().trim().trimEnd('/')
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
                    throw IllegalStateException("Endpoint error (${resp.code}): $detail")
                }
                val root = json.parseToJsonElement(body).jsonObject
                root["data"]?.jsonArray.orEmpty().mapNotNull {
                    it.jsonObject["id"]?.jsonPrimitive?.contentOrNull
                }
            }
        }
    }

    private fun buildPayload(request: ReasoningRequest, model: String): JsonObject = buildJsonObject {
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
                    if (msg.role == MessageRole.USER || msg.role == MessageRole.ASSISTANT) {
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

                request.priorToolRounds.forEach { (calls, outcomes) ->
                    add(
                        buildJsonObject {
                            put("role", "assistant")
                            put("content", "")
                            put(
                                "tool_calls",
                                buildJsonArray {
                                    calls.forEach { call ->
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
                    outcomes.forEach { outcome ->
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

        val tools = request.toolRegistry.toOpenAiTools(request.policyContext)
        if (tools.isNotEmpty()) {
            put("tools", tools)
            put("tool_choice", "auto")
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
        json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    private fun jsonElementToString(element: JsonElement): String =
        if (element is JsonPrimitive) element.content else element.toString()

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
