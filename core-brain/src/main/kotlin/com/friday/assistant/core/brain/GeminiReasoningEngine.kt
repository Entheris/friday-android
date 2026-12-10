package com.friday.assistant.core.brain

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
 */
class GeminiReasoningEngine(
    private val apiKeyProvider: () -> String?,
    private val modelProvider: () -> String,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) : ReasoningEngine {

    override val providerName: String = "Gemini API"

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun generate(request: ReasoningRequest): EngineResponse = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext EngineResponse.NotConfigured(
                "Gemini API key is not configured yet. Add your key in Settings -> AI Provider.",
            )
        }

        val model = modelProvider().trim().ifEmpty { DEFAULT_MODEL }.removePrefix("models/")
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models/$model:generateContent"
        val payload = buildRequestPayload(request)

        val httpReq = Request.Builder()
            .url(endpoint)
            .header("x-goog-api-key", apiKey)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        runCatching {
            httpClient.newCall(httpReq).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractErrorMessage(body) ?: "HTTP ${resp.code}"
                    return@use EngineResponse.Failure("Gemini API error (${resp.code}): $detail")
                }
                parseGenerateResponse(body, model)
            }
        }.getOrElse { err ->
            EngineResponse.Failure("Network request to Gemini failed: ${err.message ?: err::class.simpleName}")
        }
    }

    override suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key saved."))
        }
        val modelsResult = listAvailableModels()
        modelsResult.map { models ->
            val current = modelProvider().trim().ifEmpty { DEFAULT_MODEL }
            val matched = models.any { it.equals(current, ignoreCase = true) }
            if (matched) {
                "Connected to Gemini API (${models.size} models available; '$current' verified)."
            } else {
                "Connected to Gemini API (${models.size} models found). Note: '$current' was not in the returned list—you can pick one in Settings."
            }
        }
    }

    override suspend fun listAvailableModels(): Result<List<String>> = withContext(Dispatchers.IO) {
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No Gemini API key saved."))
        }
        val endpoint = "${baseUrl.trimEnd('/')}/v1beta/models"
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
                    throw IllegalStateException("Gemini API (${resp.code}): $detail")
                }
                val root = json.parseToJsonElement(body).jsonObject
                val models = root["models"]?.jsonArray.orEmpty().mapNotNull { item ->
                    val obj = item.jsonObject
                    val methods = obj["supportedGenerationMethods"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/")
                    if (name != null && methods.contains("generateContent")) name else null
                }
                models
            }
        }
    }

    private fun buildRequestPayload(request: ReasoningRequest): JsonObject = buildJsonObject {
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

        put(
            "contents",
            buildJsonArray {
                // Recent history
                request.history.takeLast(14).forEach { msg ->
                    if (msg.role == MessageRole.USER || msg.role == MessageRole.ASSISTANT) {
                        val role = if (msg.role == MessageRole.USER) "user" else "model"
                        add(
                            buildJsonObject {
                                put("role", role)
                                put(
                                    "parts",
                                    buildJsonArray {
                                        add(buildJsonObject { put("text", msg.content) })
                                    },
                                )
                            },
                        )
                    }
                }

                // Current user turn (+ optional visual frame and/or verified owner audio clip)
                add(
                    buildJsonObject {
                        put("role", "user")
                        put(
                            "parts",
                            buildJsonArray {
                                add(buildJsonObject { put("text", request.userPrompt) })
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

                // Prior tool call & response rounds in this turn
                request.priorToolRounds.forEach { (calls, outcomes) ->
                    add(
                        buildJsonObject {
                            put("role", "model")
                            put(
                                "parts",
                                buildJsonArray {
                                    calls.forEach { call ->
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
                                            },
                                        )
                                    }
                                },
                            )
                        },
                    )
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    outcomes.forEach { outcome ->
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
        val parts = candidates[0].jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray.orEmpty()
        val textPieces = mutableListOf<String>()
        val calls = mutableListOf<ToolCallRequest>()

        parts.forEach { partEl ->
            val part = partEl.jsonObject
            part["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                textPieces.add(it)
            }
            part["functionCall"]?.jsonObject?.let { fc ->
                val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val argsObj = fc["args"]?.jsonObject
                val argsMap = buildMap {
                    argsObj?.forEach { (k, v) ->
                        put(k, jsonElementToString(v))
                    }
                }
                if (name.isNotEmpty()) {
                    calls.add(ToolCallRequest(id = UUID.randomUUID().toString(), name = name, arguments = argsMap))
                }
            }
        }

        if (calls.isNotEmpty()) {
            return EngineResponse.ToolCalls(
                calls = calls,
                interimText = textPieces.joinToString("\n").takeIf { it.isNotBlank() },
                modelUsed = "gemini/$model",
            )
        }

        val finalText = textPieces.joinToString("\n").trim()
        if (finalText.isEmpty()) {
            return EngineResponse.Failure("Gemini returned an empty response.")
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
        const val DEFAULT_MODEL = "gemini-4-hydrogen"
        val PRESET_MODELS = listOf(
            "gemini-4-hydrogen",
            "gemini-4-neon",
            "gemini-3.8-flash",
            "gemini-2.5-flash",
            "gemini-2.5-pro",
        )
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
