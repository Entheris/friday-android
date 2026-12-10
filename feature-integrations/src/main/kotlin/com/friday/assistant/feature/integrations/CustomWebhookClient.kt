package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.CustomWebhookTool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * User-extensible "Do Anything" HTTP Webhook executor (for Home Assistant, n8n, PC scripts, smart home, custom APIs).
 * Protected behind opt-in + SecurityPolicy confirmation gates in ToolRegistry.
 */
class CustomWebhookClient(
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun execute(tool: CustomWebhookTool, input: String): Result<String> = withContext(Dispatchers.IO) {
        val url = tool.url.trim()
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return@withContext Result.failure(IllegalArgumentException("Webhook URL must start with http:// or https://"))
        }
        val method = tool.method.trim().uppercase().ifEmpty { "POST" }
        if (method !in setOf("GET", "POST", "PUT", "PATCH", "DELETE")) {
            return@withContext Result.failure(IllegalArgumentException("Unsupported HTTP method: $method"))
        }

        runCatching {
            val renderedUrl = url.replace("{{input}}", java.net.URLEncoder.encode(input, "UTF-8"))
            val builder = Request.Builder().url(renderedUrl)

            // Parse optional user-defined headers JSON
            if (tool.headersJson.isNotBlank() && tool.headersJson.trim() != "{}") {
                val headersObj = json.parseToJsonElement(tool.headersJson).jsonObject
                headersObj.forEach { (k, v) ->
                    val hv = v.jsonPrimitive.contentOrNull
                    if (!hv.isNullOrBlank()) builder.header(k, hv)
                }
            }

            if (method == "GET") {
                builder.get()
            } else {
                val escapedInput = input.replace("\\", "\\\\").replace("\"", "\\\"")
                val renderedBody = tool.bodyTemplate.replace("{{input}}", escapedInput)
                builder.method(method, renderedBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            }

            httpClient.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty().take(1200)
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Webhook '${tool.name}' returned HTTP ${resp.code}: ${text.take(200)}")
                }
                if (text.isBlank()) {
                    "Webhook '${tool.name}' succeeded (HTTP ${resp.code})."
                } else {
                    "Webhook '${tool.name}' (HTTP ${resp.code}): $text"
                }
            }
        }
    }
}
