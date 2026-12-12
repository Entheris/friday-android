package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.FreshnessTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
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

data class ValorantNewsItem(
    val title: String,
    val summary: String = "",
    val publishedAtMs: Long = 0L,
    val source: String = "VLR.gg",
    val isMatch: Boolean = false,
)

data class ValorantLiveSnapshot(
    val patchVersion: String = "",
    val patchBranch: String = "",
    val patchBuildDateIso: String = "",
    val patchBuildTimestampMs: Long = 0L,
    val items: List<ValorantNewsItem> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
)

/**
 * Zero-config Valorant Updates & Esports adapter.
 * Combines:
 * 1) User-configured esports endpoint (HenrikDev / PandaScore) when set and authorized
 * 2) Live Valorant game patch/version metadata via valorant-api.com (no key required)
 * 3) Live Valorant news, patch updates, and roster moves via VLR.gg RSS (no key required)
 * 4) Live/upcoming/recent VCT esports matches via vlrggapi (no key required)
 */
class ValorantEsportsClient(
    private val endpointUrlProvider: () -> String,
    private val apiKeyProvider: () -> String?,
    private val publicUpcomingFallbackUrl: String = DEFAULT_PUBLIC_UPCOMING_URL,
    private val publicResultsFallbackUrl: String = DEFAULT_PUBLIC_RESULTS_URL,
    private val gameVersionUrl: String = DEFAULT_GAME_VERSION_URL,
    private val vlrNewsRssUrl: String = DEFAULT_VLR_NEWS_RSS_URL,
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient().newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(9, TimeUnit.SECONDS)
        .build(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var lastCacheKey: String = ""
    @Volatile
    private var lastCacheAtMs: Long = 0L
    @Volatile
    private var lastCacheValue: String? = null
    @Volatile
    private var lastSnapshot: ValorantLiveSnapshot? = null

    suspend fun fetchLiveSnapshot(forceRefresh: Boolean = false): Result<ValorantLiveSnapshot> = withContext(Dispatchers.IO) {
        val existing = lastSnapshot
        if (!forceRefresh && existing != null && (System.currentTimeMillis() - existing.fetchedAtMs) < CACHE_TTL_MS) {
            return@withContext Result.success(existing)
        }
        coroutineScope {
            val versionDeferred = async {
                if (gameVersionUrl.isNotBlank()) runCatching { fetchLiveGameVersionInfo() }.getOrNull() else null
            }
            val newsDeferred = async {
                if (vlrNewsRssUrl.isNotBlank()) runCatching { fetchVlrNewsItems("") }.getOrDefault(emptyList()) else emptyList()
            }
            val upcomingDeferred = async {
                if (publicUpcomingFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicUpcomingFallbackUrl, "", "").getOrNull() else null
            }
            val resultsDeferred = async {
                if (publicResultsFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicResultsFallbackUrl, "", "").getOrNull() else null
            }

            val vInfo = versionDeferred.await()
            val newsItems = newsDeferred.await()
            val matchItems = buildList {
                listOfNotNull(upcomingDeferred.await(), resultsDeferred.await())
                    .filter { !it.contains("no Valorant matches", ignoreCase = true) }
                    .forEach { block ->
                        block.lineSequence()
                            .map { it.trim().removePrefix("- ").trim() }
                            .filter { it.isNotBlank() }
                            .take(2)
                            .forEach { line ->
                                add(
                                    ValorantNewsItem(
                                        title = line,
                                        publishedAtMs = System.currentTimeMillis(),
                                        source = "VCT Live",
                                        isMatch = true,
                                    ),
                                )
                            }
                    }
            }
            val combinedItems = (newsItems.sortedByDescending { it.publishedAtMs }.take(4) + matchItems).take(6)
            if (vInfo == null && combinedItems.isEmpty()) {
                return@coroutineScope Result.failure(IllegalStateException("Could not load live Valorant snapshot."))
            }
            val snap = ValorantLiveSnapshot(
                patchVersion = vInfo?.first.orEmpty(),
                patchBranch = vInfo?.second.orEmpty(),
                patchBuildDateIso = vInfo?.third.orEmpty(),
                patchBuildTimestampMs = vInfo?.let { FreshnessTimeFormatter.parseToEpochMillis(it.third) } ?: 0L,
                items = combinedItems,
                fetchedAtMs = System.currentTimeMillis(),
            )
            lastSnapshot = snap
            Result.success(snap)
        }
    }

    suspend fun fetchMatches(teamFilter: String = "", focus: String = "all", forceRefresh: Boolean = false): Result<String> = withContext(Dispatchers.IO) {
        val rawUrl = endpointUrlProvider().trim()
        val apiKey = apiKeyProvider()?.trim().orEmpty()
        val cleanFocus = focus.trim().lowercase()
        val cacheKey = "${rawUrl}|${teamFilter.trim().lowercase()}|$cleanFocus"
        if (!forceRefresh && lastCacheValue != null && lastCacheKey == cacheKey && (System.currentTimeMillis() - lastCacheAtMs) < CACHE_TTL_MS) {
            return@withContext Result.success(lastCacheValue!!)
        }
        val includeUpdates = cleanFocus.isEmpty() || cleanFocus == "all" || cleanFocus.contains("update") || cleanFocus.contains("patch") || cleanFocus.contains("news")
        val includeMatches = cleanFocus.isEmpty() || cleanFocus == "all" || cleanFocus.contains("match") || cleanFocus.contains("esport") || cleanFocus.contains("vct") || teamFilter.isNotBlank()

        // 1. Try user's custom endpoint first if configured (e.g. HenrikDev with API key)
        if (rawUrl.isNotEmpty() && includeMatches) {
            val url = normalizeEndpointUrl(rawUrl)
            if (!url.startsWith("https://") && !url.startsWith("http://")) {
                return@withContext Result.failure(IllegalArgumentException("Valorant endpoint must start with http:// or https://"))
            }
            val customResult = fetchSingleEndpoint(url, apiKey, teamFilter)
            if (customResult.isSuccess && !includeUpdates) {
                return@withContext customResult
            }
            if (customResult.isSuccess && publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank()) {
                return@withContext customResult
            }
            if (customResult.isFailure && publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank() && gameVersionUrl.isBlank()) {
                return@withContext customResult
            }
        }

        if (publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank() && gameVersionUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Valorant esports feed URL is not configured yet. Add your esports API endpoint in Settings -> Voice & AI.",
                ),
            )
        }

        coroutineScope {
            val versionDeferred = async {
                if (includeUpdates && gameVersionUrl.isNotBlank()) runCatching { fetchLiveGameVersion() }.getOrNull() else null
            }
            val newsDeferred = async {
                if (includeUpdates && vlrNewsRssUrl.isNotBlank()) runCatching { fetchVlrNewsHeadlines(teamFilter) }.getOrNull() else null
            }
            val upcomingDeferred = async {
                if (includeMatches && publicUpcomingFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicUpcomingFallbackUrl, "", teamFilter).getOrNull() else null
            }
            val resultsDeferred = async {
                if (includeMatches && publicResultsFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicResultsFallbackUrl, "", teamFilter).getOrNull() else null
            }

            val sections = mutableListOf<String>()
            versionDeferred.await()?.takeIf { it.isNotBlank() }?.let { sections.add(it) }
            newsDeferred.await()?.takeIf { it.isNotBlank() }?.let { sections.add("Latest Valorant News & Updates (VLR.gg):\n$it") }
            upcomingDeferred.await()?.takeIf { !it.contains("no Valorant matches", ignoreCase = true) }?.let {
                sections.add("Upcoming Valorant Matches:\n$it")
            }
            resultsDeferred.await()?.takeIf { !it.contains("no Valorant matches", ignoreCase = true) }?.let {
                sections.add("Recent Valorant Results:\n$it")
            }

            if (sections.isEmpty()) {
                Result.failure(
                    IllegalStateException(
                        if (teamFilter.isNotBlank()) {
                            "No live Valorant updates or matches found matching '$teamFilter'."
                        } else {
                            "Could not retrieve live Valorant updates right now."
                        },
                    ),
                )
            } else {
                val combined = sections.joinToString("\n\n")
                lastCacheKey = cacheKey
                lastCacheAtMs = System.currentTimeMillis()
                lastCacheValue = combined
                Result.success(combined)
            }
        }
    }

    private fun fetchLiveGameVersionInfo(): Triple<String, String, String>? {
        val req = Request.Builder()
            .url(gameVersionUrl)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.7")
            .get()
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val data = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject["data"]?.jsonObject ?: return null
            val version = data["version"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val branch = data["branch"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val buildDate = data["buildDate"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (version.isBlank()) null else Triple(version, branch, buildDate)
        }
    }

    private fun fetchLiveGameVersion(): String {
        val info = fetchLiveGameVersionInfo() ?: return ""
        val (version, branch, buildDateRaw) = info
        val ts = FreshnessTimeFormatter.parseToEpochMillis(buildDateRaw)
        val rel = FreshnessTimeFormatter.formatRelativeAgo(ts)
        val dateSummary = if (rel.isNotBlank()) rel else buildDateRaw.take(10)
        return "Valorant Live Patch/Client: v$version ($branch, released $dateSummary)"
    }

    private fun fetchVlrNewsItems(filterText: String): List<ValorantNewsItem> {
        val req = Request.Builder()
            .url(vlrNewsRssUrl)
            .header("User-Agent", "FRIDAY-Android-Assistant/1.7")
            .get()
            .build()
        val xmlBytes = httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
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
        val filter = filterText.trim().lowercase()
        val parsed = mutableListOf<ValorantNewsItem>()
        for (i in 0 until minOf(items.length, 12)) {
            val el = items.item(i) as? Element ?: continue
            val title = HtmlSanitizer.cleanHtml(el.getElementsByTagName("title").item(0)?.textContent.orEmpty())
            if (title.isBlank()) continue
            val rawDesc = HtmlSanitizer.truncateCleanly(
                HtmlSanitizer.cleanHtml(el.getElementsByTagName("description").item(0)?.textContent.orEmpty()),
                200,
            )
            val pubRaw = el.getElementsByTagName("pubDate").item(0)?.textContent.orEmpty().trim()
            val pubMs = FreshnessTimeFormatter.parseToEpochMillis(pubRaw)
            val searchable = "$title $rawDesc".lowercase()
            if (filter.isEmpty() || searchable.contains(filter)) {
                parsed.add(
                    ValorantNewsItem(
                        title = title,
                        summary = if (rawDesc.equals(title, ignoreCase = true)) "" else rawDesc,
                        publishedAtMs = pubMs,
                        source = "VLR.gg",
                        isMatch = false,
                    ),
                )
            }
        }
        return parsed.sortedByDescending { it.publishedAtMs }
    }

    private fun fetchVlrNewsHeadlines(filterText: String): String {
        val items = fetchVlrNewsItems(filterText).take(5)
        if (items.isEmpty()) return ""
        val lines = items.map { item ->
            val age = FreshnessTimeFormatter.formatRelativeAgo(item.publishedAtMs)
            val datePart = if (age.isNotBlank()) " [$age]" else ""
            val snippetPart = if (item.summary.isNotBlank()) " — ${item.summary}" else ""
            "- ${item.title}$datePart$snippetPart"
        }
        return lines.joinToString("\n") + "\n(Note: Report only what is explicitly stated above, citing dates/recency; use web_research to cross-check any implied team departure or role change.)"
    }

    private fun fetchSingleEndpoint(url: String, apiKey: String, teamFilter: String): Result<String> = runCatching {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "FRIDAY-Android-Assistant/1.4")
            .get()
        if (apiKey.isNotEmpty()) {
            if (url.contains("henrikdev.xyz", ignoreCase = true)) {
                reqBuilder.header("Authorization", apiKey)
            } else {
                reqBuilder.header("Authorization", "Bearer $apiKey")
            }
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val detail = runCatching {
                    val root = json.parseToJsonElement(body).jsonObject
                    root["errors"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                        ?: root["message"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                throw IllegalStateException(
                    "Valorant esports endpoint returned HTTP ${resp.code}${if (!detail.isNullOrBlank()) ": $detail" else "."}",
                )
            }
            val parsed = json.parseToJsonElement(body)
            val matchArray = extractMatchArray(parsed)
            if (matchArray.isEmpty()) {
                return@use "Endpoint responded cleanly, but no Valorant matches were listed."
            }
            val filter = teamFilter.trim().lowercase()
            val lines = matchArray.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val summary = summarizeMatchObject(obj)
                if (filter.isEmpty() || summary.lowercase().contains(filter)) summary else null
            }.take(6)

            if (lines.isEmpty()) {
                "No Valorant matches matched '$teamFilter'."
            } else {
                lines.joinToString("\n") { "- $it" }
            }
        }
    }

    private fun extractMatchArray(element: kotlinx.serialization.json.JsonElement): JsonArray = when (element) {
        is JsonArray -> element
        is JsonObject -> {
            element["data"]?.let { d ->
                when (d) {
                    is JsonArray -> d
                    is JsonObject -> d["segments"]?.jsonArray ?: d["matches"]?.jsonArray ?: JsonArray(emptyList())
                    else -> JsonArray(emptyList())
                }
            } ?: element["matches"]?.jsonArray ?: JsonArray(emptyList())
        }
        else -> JsonArray(emptyList())
    }

    private fun summarizeMatchObject(obj: JsonObject): String {
        val henrikTeams = obj["match"]?.jsonObject?.get("teams")?.jsonArray
        if (henrikTeams != null && henrikTeams.size >= 2) {
            val t1 = henrikTeams[0].jsonObject
            val t2 = henrikTeams[1].jsonObject
            val n1 = t1["name"]?.jsonPrimitive?.contentOrNull ?: "TBD"
            val n2 = t2["name"]?.jsonPrimitive?.contentOrNull ?: "TBD"
            val w1 = t1["game_wins"]?.jsonPrimitive?.intOrNull
            val w2 = t2["game_wins"]?.jsonPrimitive?.intOrNull
            val league = obj["league"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val state = obj["state"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val matchup = if (w1 != null && w2 != null && state != "unstarted") "$n1 $w1 - $w2 $n2" else "$n1 vs $n2"
            return listOf(matchup, league, state).filter { it.isNotBlank() }.joinToString(" | ")
        }

        val team1 = obj["team1"]?.jsonPrimitive?.contentOrNull
            ?: obj["opponents"]?.jsonArray?.getOrNull(0)?.jsonObject?.get("opponent")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        val team2 = obj["team2"]?.jsonPrimitive?.contentOrNull
            ?: obj["opponents"]?.jsonArray?.getOrNull(1)?.jsonObject?.get("opponent")?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
        val name = obj["name"]?.jsonPrimitive?.contentOrNull
        val event = obj["tournament_name"]?.jsonPrimitive?.contentOrNull
            ?: obj["match_event"]?.jsonPrimitive?.contentOrNull
            ?: obj["league"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            ?: ""
        val status = obj["status"]?.jsonPrimitive?.contentOrNull
            ?: obj["state"]?.jsonPrimitive?.contentOrNull
            ?: obj["time_until_match"]?.jsonPrimitive?.contentOrNull
            ?: obj["time_completed"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val score1 = obj["score1"]?.jsonPrimitive?.contentOrNull
        val score2 = obj["score2"]?.jsonPrimitive?.contentOrNull

        val title = when {
            team1 != null && team2 != null -> {
                if (score1 != null && score2 != null) "$team1 $score1 - $score2 $team2" else "$team1 vs $team2"
            }
            !name.isNullOrBlank() -> name
            else -> obj.toString().take(120)
        }
        return listOf(title, event, status).filter { it.isNotBlank() }.joinToString(" | ")
    }

    companion object {
        private const val CACHE_TTL_MS = 120_000L
        const val DEFAULT_PUBLIC_UPCOMING_URL = "https://vlrggapi.vercel.app/match?q=upcoming"
        const val DEFAULT_PUBLIC_RESULTS_URL = "https://vlrggapi.vercel.app/match?q=results"
        const val DEFAULT_GAME_VERSION_URL = "https://valorant-api.com/v1/version"
        const val DEFAULT_VLR_NEWS_RSS_URL = "https://www.vlr.gg/rss"

        fun normalizeEndpointUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            return if (trimmed.equals("https://henrikdev.xyz", ignoreCase = true) ||
                trimmed.equals("http://henrikdev.xyz", ignoreCase = true) ||
                trimmed.equals("https://api.henrikdev.xyz", ignoreCase = true)
            ) {
                "https://api.henrikdev.xyz/valorant/v1/esports/schedule"
            } else {
                trimmed
            }
        }
    }
}
