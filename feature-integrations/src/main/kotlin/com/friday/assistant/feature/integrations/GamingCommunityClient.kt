package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.FreshnessTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class FreeGameDrop(
    val title: String,
    val platforms: String,
    val worth: String,
    val type: String,
    val publishedAtMs: Long = 0L,
)

data class SteamDealItem(
    val name: String,
    val discountPercent: Int,
    val priceDisplay: String,
    val section: String,
)

data class GamingCommunitySnapshot(
    val fetchedAtMs: Long,
    val headlines: List<WorldHeadline>,
    val freeDrops: List<FreeGameDrop>,
    val steamHighlights: List<SteamDealItem>,
    val failedSources: List<String>,
) {
    fun toBriefingText(topic: String = ""): String = buildString {
        val t = topic.trim().lowercase()
        val wantFree = t.isEmpty() || t.contains("free") || t.contains("giveaway") || t.contains("drop") || t.contains("epic")
        val wantSteam = t.isEmpty() || t.contains("steam") || t.contains("sale") || t.contains("deal") || t.contains("top") || t.contains("pc")
        val wantNews = t.isEmpty() || (!t.contains("only free") && !t.contains("only steam"))

        if (wantNews && headlines.isNotEmpty()) {
            appendLine("Gaming Community Headlines (latest first):")
            headlines.take(6).forEach { h ->
                val age = FreshnessTimeFormatter.formatRelativeAgo(h.publishedAtMs)
                val agePart = if (age.isNotBlank()) " · $age" else ""
                appendLine("- [${h.source}$agePart] ${h.title}")
            }
            appendLine()
        }
        if (wantFree && freeDrops.isNotEmpty()) {
            appendLine("Active Free Games & Community Drops (GamerPower):")
            freeDrops.take(5).forEach { g ->
                val worthTxt = if (g.worth.isNotBlank() && g.worth != "N/A") " (was ${g.worth})" else ""
                val age = FreshnessTimeFormatter.formatRelativeAgo(g.publishedAtMs)
                val agePart = if (age.isNotBlank()) " · posted $age" else ""
                appendLine("- ${g.title} [${g.platforms}]$worthTxt$agePart")
            }
            appendLine()
        }
        if (wantSteam && steamHighlights.isNotEmpty()) {
            appendLine("Steam Philippines Highlights:")
            steamHighlights.take(6).forEach { s ->
                val disc = if (s.discountPercent > 0) " -${s.discountPercent}%" else ""
                appendLine("- [${s.section}] ${s.name}: ${s.priceDisplay}$disc")
            }
        }
        if (headlines.isEmpty() && freeDrops.isEmpty() && steamHighlights.isEmpty()) {
            append("No live gaming community updates could be retrieved right now.")
        }
    }.trim()
}

/**
 * Zero-key General Gaming Community API client combining:
 * 1) Steam Philippines Featured Categories API (top sellers & PHP specials)
 * 2) GamerPower Live Free Games & Giveaways JSON API
 * 3) IGN, PC Gamer, and Dexerto Gaming live RSS feeds (fetched in parallel)
 */
class GamingCommunityClient(
    private val steamFeaturedUrl: String = DEFAULT_STEAM_URL,
    private val gamerPowerUrl: String = DEFAULT_GAMERPOWER_URL,
    private val gamingRssFeeds: List<String> = DEFAULT_GAMING_FEEDS,
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient().newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedSnapshot: GamingCommunitySnapshot? = null

    suspend fun fetchSnapshot(forceRefresh: Boolean = false): GamingCommunitySnapshot = withContext(Dispatchers.IO) {
        val existing = cachedSnapshot
        if (!forceRefresh && existing != null && (System.currentTimeMillis() - existing.fetchedAtMs) < CACHE_TTL_MS) {
            return@withContext existing
        }
        val failures = mutableListOf<String>()

        coroutineScope {
            val steamDeferred = async { runCatching { fetchSteamHighlights() } }
            val dropsDeferred = async { runCatching { fetchFreeDrops() } }
            val rssDeferred = gamingRssFeeds.map { url ->
                async { url to runCatching { fetchRssHeadlines(url, maxItems = 3) } }
            }

            val steamItems = steamDeferred.await().getOrElse {
                failures.add("Steam (${it.message ?: "error"})")
                emptyList()
            }
            val freeDrops = dropsDeferred.await().getOrElse {
                failures.add("GamerPower (${it.message ?: "error"})")
                emptyList()
            }
            val headlines = mutableListOf<WorldHeadline>()
            rssDeferred.awaitAll().forEach { (url, res) ->
                res.onSuccess { headlines.addAll(it) }
                    .onFailure { failures.add("$url (${it.message ?: "error"})") }
            }

            val snapshot = GamingCommunitySnapshot(
                fetchedAtMs = System.currentTimeMillis(),
                headlines = headlines.sortedByDescending { it.publishedAtMs },
                freeDrops = freeDrops.sortedByDescending { it.publishedAtMs },
                steamHighlights = steamItems,
                failedSources = failures,
            )
            cachedSnapshot = snapshot
            snapshot
        }
    }

    private fun fetchSteamHighlights(): List<SteamDealItem> {
        if (steamFeaturedUrl.isBlank()) return emptyList()
        val req = Request.Builder()
            .url(steamFeaturedUrl)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.4")
            .get()
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val results = mutableListOf<SteamDealItem>()

            fun parseSection(key: String, label: String, limit: Int) {
                val items = root[key]?.jsonObject?.get("items")?.jsonArray.orEmpty()
                for (el in items.take(limit)) {
                    val obj = el.jsonObject
                    val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (name.isBlank()) continue
                    val discount = obj["discount_percent"]?.jsonPrimitive?.intOrNull ?: 0
                    val finalPrice = obj["final_price"]?.jsonPrimitive?.intOrNull ?: 0
                    val currency = obj["currency"]?.jsonPrimitive?.contentOrNull ?: "PHP"
                    val symbol = if (currency.equals("PHP", ignoreCase = true)) "₱" else "$currency "
                    val priceStr = if (finalPrice <= 0) "Free" else "$symbol${String.format("%.0f", finalPrice / 100.0)}"
                    results.add(SteamDealItem(name = name, discountPercent = discount, priceDisplay = priceStr, section = label))
                }
            }

            parseSection("specials", "Steam Deal", 3)
            parseSection("top_sellers", "Top Seller", 3)
            results
        }
    }

    private fun fetchFreeDrops(): List<FreeGameDrop> {
        if (gamerPowerUrl.isBlank()) return emptyList()
        val req = Request.Builder()
            .url(gamerPowerUrl)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.4")
            .get()
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
            arr.take(6).mapNotNull { el ->
                val obj = el.jsonObject
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val pubRaw = obj["published_date"]?.jsonPrimitive?.contentOrNull.orEmpty()
                FreeGameDrop(
                    title = title,
                    platforms = obj["platforms"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "PC" },
                    worth = obj["worth"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    type = obj["type"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty(),
                    publishedAtMs = FreshnessTimeFormatter.parseToEpochMillis(pubRaw),
                )
            }
        }
    }

    private fun fetchRssHeadlines(url: String, maxItems: Int): List<WorldHeadline> {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.4")
            .get()
            .build()
        val xmlBytes = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            resp.body?.bytes() ?: ByteArray(0)
        }
        if (xmlBytes.isEmpty()) return emptyList()

        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            isExpandEntityReferences = false
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        val items = doc.getElementsByTagName("item")
        val source = when {
            url.contains("ign", ignoreCase = true) -> "IGN"
            url.contains("pcgamer", ignoreCase = true) -> "PC Gamer"
            url.contains("dexerto", ignoreCase = true) -> "Dexerto"
            else -> "Gaming"
        }
        val list = mutableListOf<WorldHeadline>()
        for (i in 0 until minOf(items.length, maxItems)) {
            val el = items.item(i) as? Element ?: continue
            val title = HtmlSanitizer.cleanHtml(el.getElementsByTagName("title").item(0)?.textContent.orEmpty())
            if (title.isBlank()) continue
            val desc = HtmlSanitizer.truncateCleanly(
                HtmlSanitizer.cleanHtml(el.getElementsByTagName("description").item(0)?.textContent.orEmpty()),
                180,
            )
            val link = el.getElementsByTagName("link").item(0)?.textContent.orEmpty().trim()
            val pub = el.getElementsByTagName("pubDate").item(0)?.textContent.orEmpty().trim()
            val pubMs = FreshnessTimeFormatter.parseToEpochMillis(pub)
            list.add(WorldHeadline(source = source, title = title, summary = desc, link = link, published = pub, category = "Gaming", publishedAtMs = pubMs))
        }
        return list
    }

    companion object {
        private const val CACHE_TTL_MS = 180_000L
        const val DEFAULT_STEAM_URL = "https://store.steampowered.com/api/featuredcategories?cc=ph&l=english"
        const val DEFAULT_GAMERPOWER_URL = "https://www.gamerpower.com/api/giveaways?sort-by=date"
        val DEFAULT_GAMING_FEEDS = listOf(
            "https://feeds.feedburner.com/ign/games-all",
            "https://www.pcgamer.com/rss/",
            "https://www.dexerto.com/gaming/feed/",
        )
    }
}
