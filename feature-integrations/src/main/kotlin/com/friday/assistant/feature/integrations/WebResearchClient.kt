package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * Opt-in grounded web lookup (Wikipedia REST summary + safe HTTPS text extraction).
 */
class WebResearchClient(
    private val wikiBaseUrl: String = "https://en.wikipedia.org/api/rest_v1",
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookupTopicOrUrl(queryOrUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = queryOrUrl.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Query or URL is empty."))
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            fetchWebPageExcerpt(trimmed)
        } else {
            fetchWikipediaSummary(trimmed)
        }
    }

    private fun fetchWikipediaSummary(topic: String): Result<String> = runCatching {
        val encoded = URLEncoder.encode(topic.replace(" ", "_"), "UTF-8")
        val url = "${wikiBaseUrl.trimEnd('/')}/page/summary/$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.0 (https://github.com)")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) {
                throw IllegalStateException("No Wikipedia summary found for '$topic'.")
            }
            if (!resp.isSuccessful) {
                throw IllegalStateException("Wikipedia lookup failed (HTTP ${resp.code}).")
            }
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val title = root["title"]?.jsonPrimitive?.contentOrNull ?: topic
            val extract = root["extract"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val pageUrl = root["content_urls"]?.jsonObject
                ?.get("desktop")?.jsonObject
                ?.get("page")?.jsonPrimitive?.contentOrNull
                .orEmpty()
            buildString {
                appendLine("$title:")
                appendLine(extract.take(900))
                if (pageUrl.isNotBlank()) append("Source: $pageUrl")
            }.trim()
        }
    }

    private fun fetchWebPageExcerpt(url: String): Result<String> = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.0")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code} fetching $url")
            val html = resp.body?.string().orEmpty().take(120_000)
            val stripped = html
                .replace(Regex("(?is)<script.*?</script>"), " ")
                .replace(Regex("(?is)<style.*?</style>"), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            "Fetched excerpt from $url:\n${stripped.take(1200)}"
        }
    }
}
