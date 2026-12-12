package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.FreshnessTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class WorldHeadline(
    val source: String,
    val title: String,
    val summary: String,
    val link: String,
    val published: String,
    val category: String,
    val publishedAtMs: Long = 0L,
)

data class WorldMonitorSnapshot(
    val fetchedAtMs: Long,
    val headlines: List<WorldHeadline>,
    val failedSources: List<String>,
) {
    fun toBriefingText(maxItems: Int = 8): String = buildString {
        if (headlines.isEmpty()) {
            append("No live headlines could be retrieved.")
            if (failedSources.isNotEmpty()) {
                append(" Failed feeds: ${failedSources.joinToString()}.")
            }
            return@buildString
        }
        appendLine("Live World Monitor Headlines (${headlines.size} fetched, newest first):")
        headlines.take(maxItems).forEachIndexed { index, item ->
            val age = FreshnessTimeFormatter.formatRelativeAgo(item.publishedAtMs)
            val ageTag = if (age.isNotBlank()) " · $age" else ""
            appendLine("${index + 1}. [${item.category} / ${item.source}$ageTag] ${item.title}")
            if (item.summary.isNotBlank()) {
                appendLine("   ${HtmlSanitizer.truncateCleanly(item.summary, 160)}")
            }
        }
        if (failedSources.isNotEmpty()) {
            appendLine("(Unavailable feeds: ${failedSources.joinToString()})")
        }
    }.trim()
}

/**
 * Opt-in live global briefing client inspired by the FRIDAY World Monitor flow.
 * Fetches open RSS/Atom feeds with secure XML parsing (XXE disabled) and requires no API keys.
 */
class WorldMonitorClient(
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient().newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
) {

    suspend fun fetchSnapshot(feedUrls: List<String>, maxPerFeed: Int = 4): WorldMonitorSnapshot =
        withContext(Dispatchers.IO) {
            val validUrls = feedUrls.map { it.trim() }.filter { it.startsWith("http://") || it.startsWith("https://") }
            val perFeedResults = coroutineScope {
                validUrls.map { url ->
                    async(Dispatchers.IO) {
                        url to runCatching {
                            val req = Request.Builder()
                                .url(url)
                                .header("User-Agent", "FRIDAY-Android-Assistant/1.3")
                                .get()
                                .build()
                            httpClient.newCall(req).execute().use { resp ->
                                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                                val xml = resp.body?.bytes() ?: ByteArray(0)
                                parseFeedXml(xml, url, maxPerFeed)
                            }
                        }
                    }
                }.awaitAll()
            }

            val allHeadlines = mutableListOf<WorldHeadline>()
            val failures = mutableListOf<String>()
            perFeedResults.forEach { (url, res) ->
                res.onSuccess { allHeadlines.addAll(it) }
                    .onFailure { failures.add("$url (${it.message ?: "error"})") }
            }

            val categoryOrder = mapOf("Bacolod & Negros" to 0, "Philippines" to 1, "Asia & World" to 2)
            val sortedHeadlines = allHeadlines.sortedWith(
                compareBy<WorldHeadline> { categoryOrder[it.category] ?: 3 }
                    .thenByDescending { it.publishedAtMs },
            )

            WorldMonitorSnapshot(
                fetchedAtMs = System.currentTimeMillis(),
                headlines = sortedHeadlines,
                failedSources = failures,
            )
        }

    internal fun parseFeedXml(xmlBytes: ByteArray, feedUrl: String, maxItems: Int): List<WorldHeadline> {
        if (xmlBytes.isEmpty()) return emptyList()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            // Hardening against XXE attacks while still accepting standard RSS XML feeds
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        doc.documentElement.normalize()

        val sourceLabel = inferSourceLabel(feedUrl)
        val category = inferCategory(feedUrl)

        val results = mutableListOf<WorldHeadline>()

        // RSS <item> nodes
        val rssItems = doc.getElementsByTagName("item")
        for (i in 0 until minOf(rssItems.length, maxItems)) {
            val el = rssItems.item(i) as? Element ?: continue
            val title = HtmlSanitizer.cleanHtml(childText(el, "title"))
            if (title.isBlank()) continue
            val desc = HtmlSanitizer.truncateCleanly(HtmlSanitizer.cleanHtml(childText(el, "description")), 220)
            val link = childText(el, "link")
            val pub = childText(el, "pubDate")
            val pubMs = FreshnessTimeFormatter.parseToEpochMillis(pub)
            results.add(WorldHeadline(sourceLabel, title, desc, link, pub, category, pubMs))
        }

        // Atom <entry> nodes if RSS yielded nothing
        if (results.isEmpty()) {
            val atomEntries = doc.getElementsByTagName("entry")
            for (i in 0 until minOf(atomEntries.length, maxItems)) {
                val el = atomEntries.item(i) as? Element ?: continue
                val title = HtmlSanitizer.cleanHtml(childText(el, "title"))
                if (title.isBlank()) continue
                val desc = HtmlSanitizer.truncateCleanly(
                    HtmlSanitizer.cleanHtml(childText(el, "summary").ifBlank { childText(el, "content") }),
                    220,
                )
                val linkEl = el.getElementsByTagName("link").item(0) as? Element
                val link = linkEl?.getAttribute("href").orEmpty().ifBlank { childText(el, "link") }
                val pub = childText(el, "updated").ifBlank { childText(el, "published") }
                val pubMs = FreshnessTimeFormatter.parseToEpochMillis(pub)
                results.add(WorldHeadline(sourceLabel, title, desc, link, pub, category, pubMs))
            }
        }

        return results
    }

    private fun childText(parent: Element, tagName: String): String {
        val list = parent.getElementsByTagName(tagName)
        return if (list.length > 0) list.item(0).textContent.orEmpty().trim() else ""
    }

    private fun inferSourceLabel(url: String): String {
        val l = url.lowercase()
        return when {
            l.contains("visayandailystar") -> "Visayan Daily Star"
            l.contains("digicastnegros") -> "Digicast Negros"
            l.contains("gmanetwork") -> "GMA News"
            l.contains("inquirer.net") -> "Inquirer"
            l.contains("rappler.com") -> "Rappler"
            l.contains("philstar.com") -> "Philstar"
            l.contains("mb.com.ph") -> "Manila Bulletin"
            l.contains("abs-cbn") -> "ABS-CBN News"
            l.contains("bbc.co.uk") -> "BBC News"
            l.contains("nasa.gov") -> "NASA"
            else -> runCatching {
                java.net.URI(url).host?.removePrefix("www.")?.removePrefix("feeds.") ?: url
            }.getOrDefault(url)
        }
    }

    private fun inferCategory(url: String): String {
        val l = url.lowercase()
        return when {
            l.contains("visayandailystar") || l.contains("digicastnegros") -> "Bacolod & Negros"
            l.contains("gmanetwork") ||
                l.contains("inquirer.net") ||
                l.contains("rappler.com") ||
                l.contains("philstar.com") ||
                l.contains("mb.com.ph") ||
                l.contains("abs-cbn") ||
                l.contains("manilatimes") ||
                l.contains(".ph/") -> "Philippines"
            l.contains("asia") -> "Asia & World"
            l.contains("nasa") || l.contains("space") -> "Space & Science"
            l.contains("tech") || l.contains("arstechnica") || l.contains("verge") -> "Technology"
            l.contains("sport") || l.contains("esport") -> "Sports"
            l.contains("finance") || l.contains("bloomberg") || l.contains("market") -> "Markets"
            else -> "World"
        }
    }
}
