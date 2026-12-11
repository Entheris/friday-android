package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Multi-source live grounded lookup engine (opt-in, zero API keys required):
 * 1) Direct HTTPS webpage excerpt when given a full URL
 * 2) Live Google News PH RSS Search for current events, local city news (e.g. Bacolod City), sports, and breaking stories
 * 3) DuckDuckGo Instant Answer API + Wikipedia REST summary for factual/encyclopedic context
 */
class WebResearchClient(
    private val wikiBaseUrl: String = "https://en.wikipedia.org/api/rest_v1",
    private val googleNewsBaseUrl: String = "https://news.google.com/rss/search",
    private val duckDuckGoBaseUrl: String = "https://api.duckduckgo.com/",
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun lookupTopicOrUrl(queryOrUrl: String): Result<String> = withContext(Dispatchers.IO) {
        val trimmed = queryOrUrl.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Query or URL is empty."))
        if (trimmed.startsWith("https://") || trimmed.startsWith("http://")) {
            return@withContext fetchWebPageExcerpt(trimmed)
        }

        val sections = mutableListOf<String>()

        // 1. Live Google News PH Search (critical for local city news like Bacolod City, breaking news, esports, events)
        fetchGoogleNewsSearch(trimmed).getOrNull()?.takeIf { it.isNotBlank() }?.let {
            sections.add(it)
        }

        // 2. DuckDuckGo Instant Answer for concise factual context
        fetchDuckDuckGoInstant(trimmed).getOrNull()?.takeIf { it.isNotBlank() }?.let {
            sections.add(it)
        }

        // 3. Wikipedia fallback when live news & DDG didn't already cover an encyclopedic topic
        if (sections.isEmpty()) {
            fetchWikipediaSummary(trimmed).getOrNull()?.takeIf { it.isNotBlank() }?.let {
                sections.add(it)
            }
        }

        if (sections.isEmpty()) {
            Result.failure(IllegalStateException("No live news or factual summary was found for '$trimmed'."))
        } else {
            Result.success(sections.joinToString("\n\n"))
        }
    }

    private fun fetchGoogleNewsSearch(query: String): Result<String> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "$googleNewsBaseUrl?q=$encoded&hl=en-PH&gl=PH&ceid=PH:en"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.3")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("Google News RSS returned HTTP ${resp.code}")
            val xml = resp.body?.bytes() ?: ByteArray(0)
            if (xml.isEmpty()) return@use ""

            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            }
            val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
            val items = doc.getElementsByTagName("item")
            val lines = mutableListOf<String>()
            for (i in 0 until minOf(items.length, 6)) {
                val el = items.item(i) as? Element ?: continue
                val title = el.getElementsByTagName("title").item(0)?.textContent?.trim().orEmpty()
                if (title.isBlank()) continue
                val pubDate = el.getElementsByTagName("pubDate").item(0)?.textContent?.trim().orEmpty()
                val source = el.getElementsByTagName("source").item(0)?.textContent?.trim().orEmpty()
                val meta = listOf(source, pubDate.take(16)).filter { it.isNotBlank() }.joinToString(" · ")
                lines.add(if (meta.isNotBlank()) "- $title ($meta)" else "- $title")
            }
            if (lines.isEmpty()) "" else "Live news results for \"$query\":\n" + lines.joinToString("\n")
        }
    }

    private fun fetchDuckDuckGoInstant(query: String): Result<String> = runCatching {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "$duckDuckGoBaseUrl?q=$encoded&format=json&no_html=1&skip_disambig=1"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.3")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("DDG HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val abstractText = root["AbstractText"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val answer = root["Answer"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val heading = root["Heading"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val related = root["RelatedTopics"]?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject["Text"]?.jsonPrimitive?.contentOrNull?.trim() }
                .take(2)
            buildString {
                if (answer.isNotBlank()) appendLine("Quick answer: $answer")
                if (abstractText.isNotBlank()) {
                    if (heading.isNotBlank()) append("$heading: ")
                    appendLine(abstractText.take(500))
                } else if (related.isNotEmpty()) {
                    related.forEach { appendLine("- ${it.take(200)}") }
                }
            }.trim()
        }
    }

    private fun fetchWikipediaSummary(topic: String): Result<String> = runCatching {
        val encoded = URLEncoder.encode(topic.replace(" ", "_"), "UTF-8")
        val url = "${wikiBaseUrl.trimEnd('/')}/page/summary/$encoded"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.3 (https://github.com)")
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
            buildString {
                appendLine("$title:")
                append(extract.take(700))
            }.trim()
        }
    }

    private fun fetchWebPageExcerpt(url: String): Result<String> = runCatching {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.3")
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
