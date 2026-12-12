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
 * 2) Real-time LIVE ongoing matches with exact active map name & live round-by-round scores
 *    (vlrggapi `live_score` + vlr.orlandomm.net live match detail & backup feed, 15s live TTL)
 * 3) Live Valorant game patch/version metadata via valorant-api.com (no key required)
 * 4) Live Valorant news, patch updates, and roster moves via VLR.gg RSS (no key required)
 * 5) Upcoming & recent VCT esports matches via vlrggapi (no key required)
 */
class ValorantEsportsClient(
    private val endpointUrlProvider: () -> String,
    private val apiKeyProvider: () -> String?,
    private val publicLiveFallbackUrl: String = DEFAULT_PUBLIC_LIVE_URL,
    private val liveMatchDetailBaseUrl: String = DEFAULT_LIVE_DETAIL_BASE_URL,
    private val publicUpcomingFallbackUrl: String = DEFAULT_PUBLIC_UPCOMING_URL,
    private val publicResultsFallbackUrl: String = DEFAULT_PUBLIC_RESULTS_URL,
    private val gameVersionUrl: String = DEFAULT_GAME_VERSION_URL,
    private val vlrNewsRssUrl: String = DEFAULT_VLR_NEWS_RSS_URL,
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient().newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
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
        if (!forceRefresh && existing != null && (System.currentTimeMillis() - existing.fetchedAtMs) < SNAPSHOT_CACHE_TTL_MS) {
            return@withContext Result.success(existing)
        }
        coroutineScope {
            val versionDeferred = async {
                if (gameVersionUrl.isNotBlank()) runCatching { fetchLiveGameVersionInfo() }.getOrNull() else null
            }
            val newsDeferred = async {
                if (vlrNewsRssUrl.isNotBlank()) runCatching { fetchVlrNewsItems("") }.getOrDefault(emptyList()) else emptyList()
            }
            val liveDeferred = async {
                if (publicLiveFallbackUrl.isNotBlank() || liveMatchDetailBaseUrl.isNotBlank()) {
                    runCatching { fetchLiveOngoingMatches("") }.getOrNull()
                } else {
                    null
                }
            }
            val upcomingDeferred = async {
                if (publicUpcomingFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicUpcomingFallbackUrl, "", "").getOrNull() else null
            }
            val resultsDeferred = async {
                if (publicResultsFallbackUrl.isNotBlank()) fetchSingleEndpoint(publicResultsFallbackUrl, "", "").getOrNull() else null
            }

            val vInfo = versionDeferred.await()
            val newsItems = newsDeferred.await()
            val liveItems = liveDeferred.await()
                ?.lineSequence()
                ?.map { it.trim().removePrefix("- ").trim() }
                ?.filter { it.isNotBlank() }
                ?.take(3)
                ?.map { line ->
                    ValorantNewsItem(
                        title = line,
                        publishedAtMs = System.currentTimeMillis(),
                        source = "VLR LIVE",
                        isMatch = true,
                    )
                }
                ?.toList()
                .orEmpty()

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
                                        source = "VCT Schedule",
                                        isMatch = true,
                                    ),
                                )
                            }
                    }
            }
            val combinedItems = (liveItems + newsItems.sortedByDescending { it.publishedAtMs }.take(4) + matchItems).take(7)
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
        val includeUpdates = cleanFocus.isEmpty() || cleanFocus == "all" || cleanFocus.contains("update") || cleanFocus.contains("patch") || cleanFocus.contains("news")
        val includeMatches = cleanFocus.isEmpty() || cleanFocus == "all" || cleanFocus.contains("match") || cleanFocus.contains("esport") || cleanFocus.contains("vct") || cleanFocus.contains("live") || cleanFocus.contains("score") || teamFilter.isNotBlank()
        val ttl = if (includeMatches) LIVE_MATCH_CACHE_TTL_MS else CACHE_TTL_MS
        val cacheKey = "${rawUrl}|${teamFilter.trim().lowercase()}|$cleanFocus"
        if (!forceRefresh && lastCacheValue != null && lastCacheKey == cacheKey && (System.currentTimeMillis() - lastCacheAtMs) < ttl) {
            return@withContext Result.success(lastCacheValue!!)
        }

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
            if (customResult.isSuccess && publicLiveFallbackUrl.isBlank() && publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank()) {
                return@withContext customResult
            }
            if (customResult.isFailure && publicLiveFallbackUrl.isBlank() && publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank() && gameVersionUrl.isBlank()) {
                return@withContext customResult
            }
        }

        if (publicLiveFallbackUrl.isBlank() && liveMatchDetailBaseUrl.isBlank() && publicUpcomingFallbackUrl.isBlank() && vlrNewsRssUrl.isBlank() && gameVersionUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Valorant esports feed URL is not configured yet. Add your esports API endpoint in Settings -> Voice & AI.",
                ),
            )
        }

        coroutineScope {
            val liveDeferred = async {
                if (includeMatches && (publicLiveFallbackUrl.isNotBlank() || liveMatchDetailBaseUrl.isNotBlank())) {
                    runCatching { fetchLiveOngoingMatches(teamFilter) }.getOrNull()
                } else {
                    null
                }
            }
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
            // Always put ongoing LIVE matches at the very top so FRIDAY reports real-time scores FIRST!
            liveDeferred.await()?.takeIf { it.isNotBlank() }?.let {
                sections.add("LIVE NOW — Ongoing Valorant Matches (real-time round scores):\n$it")
            }
            upcomingDeferred.await()?.takeIf { !it.contains("no Valorant matches", ignoreCase = true) }?.let {
                sections.add("Upcoming Valorant Matches:\n$it")
            }
            resultsDeferred.await()?.takeIf { !it.contains("no Valorant matches", ignoreCase = true) }?.let {
                sections.add("Recent Valorant Results:\n$it")
            }
            versionDeferred.await()?.takeIf { it.isNotBlank() }?.let { sections.add(it) }
            newsDeferred.await()?.takeIf { it.isNotBlank() }?.let { sections.add("Latest Valorant News & Updates (VLR.gg):\n$it") }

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

    /**
     * Fetches real-time ongoing Valorant matches from vlrggapi `live_score` (primary) with automatic
     * map-name + live round-by-round enrichment via `vlr.orlandomm.net/api/v1/matches/<id>` and full backup
     * discovery via `?status=live` if `vlrggapi` hiccups.
     */
    private suspend fun fetchLiveOngoingMatches(teamFilter: String): String = coroutineScope {
        val rawSegments = mutableListOf<JsonObject>()

        // Source A: vlrggapi `live_score`
        if (publicLiveFallbackUrl.isNotBlank()) {
            runCatching {
                val req = Request.Builder()
                    .url(publicLiveFallbackUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "FRIDAY-Android-Assistant/1.8")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val parsed = json.parseToJsonElement(resp.body?.string().orEmpty())
                        extractMatchArray(parsed).mapNotNull { it as? JsonObject }.forEach { rawSegments.add(it) }
                    }
                }
            }
        }

        // Source B backup if Source A returned empty/errored: vlr.orlandomm.net `?status=live`
        if (rawSegments.isEmpty() && liveMatchDetailBaseUrl.isNotBlank()) {
            runCatching {
                val backupUrl = "${liveMatchDetailBaseUrl.trimEnd('/')}?status=live"
                val req = Request.Builder()
                    .url(backupUrl)
                    .header("Accept", "application/json")
                    .header("User-Agent", "FRIDAY-Android-Assistant/1.8")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val parsed = json.parseToJsonElement(resp.body?.string().orEmpty())
                        extractMatchArray(parsed)
                            .mapNotNull { it as? JsonObject }
                            .filter { obj ->
                                val st = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                st.equals("LIVE", ignoreCase = true)
                            }
                            .forEach { rawSegments.add(it) }
                    }
                }
            }
        }

        if (rawSegments.isEmpty()) return@coroutineScope ""

        val filtered = rawSegments.filter { obj ->
            matchesTeamFilter(extractSearchableMatchText(obj), teamFilter)
        }.ifEmpty {
            if (teamFilter.isBlank()) rawSegments else emptyList()
        }.take(4)

        if (filtered.isEmpty()) return@coroutineScope ""

        // Enrich live matches in parallel with exact active map name, format (Bo1/Bo3), and live round-by-round score!
        val enrichedLines = filtered.map { seg ->
            async {
                val matchId = seg["match_id"]?.jsonPrimitive?.contentOrNull
                    ?: seg["id"]?.jsonPrimitive?.contentOrNull
                    ?: ""
                val detailed = if (matchId.isNotBlank() && liveMatchDetailBaseUrl.isNotBlank()) {
                    runCatching { fetchLiveMatchDetail(matchId) }.getOrNull()
                } else {
                    null
                }
                detailed ?: summarizeLiveSegmentFallback(seg)
            }
        }.mapNotNull { it.await()?.takeIf { s -> s.isNotBlank() } }

        if (enrichedLines.isEmpty()) "" else enrichedLines.joinToString("\n") { "- $it" }
    }

    private fun fetchLiveMatchDetail(matchId: String): String? {
        val url = "${liveMatchDetailBaseUrl.trimEnd('/')}/$matchId"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "FRIDAY-Android-Assistant/1.8")
            .get()
            .build()
        return httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val data = root["data"]?.jsonObject ?: return null
            parseLiveMatchDetailJson(data)
        }
    }

    internal fun parseLiveMatchDetailJson(data: JsonObject): String? {
        val teams = data["teams"]?.jsonArray ?: return null
        if (teams.size < 2) return null
        val t1Obj = teams[0].jsonObject
        val t2Obj = teams[1].jsonObject
        val t1 = t1Obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "TBD" }
        val t2 = t2Obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "TBD" }
        val series1 = t1Obj["score"]?.jsonPrimitive?.intOrNull ?: t1Obj["score"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val series2 = t2Obj["score"]?.jsonPrimitive?.intOrNull ?: t2Obj["score"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()

        val eventObj = data["event"]?.jsonObject
        val eventName = eventObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val seriesStage = eventObj?.get("series")?.jsonPrimitive?.contentOrNull.orEmpty()
        val format = data["format"]?.jsonPrimitive?.contentOrNull.orEmpty()

        val maps = data["maps"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        // Active live map: prefer a map with round activity that isn't finished, otherwise the last map with rounds or first map
        val activeMap = maps.firstOrNull { m ->
            val st = m["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val hasRounds = m["rounds"]?.jsonArray?.isNotEmpty() == true || sumMapRounds(m) > 0
            hasRounds && !st.equals("completed", ignoreCase = true) && !st.equals("finished", ignoreCase = true)
        } ?: maps.lastOrNull { m ->
            m["rounds"]?.jsonArray?.isNotEmpty() == true || sumMapRounds(m) > 0
        } ?: maps.firstOrNull()

        val mapName = activeMap?.get("name")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() && !it.equals("TBD", ignoreCase = true) && !it.equals("Unknown", ignoreCase = true) }
            .orEmpty()

        // Extract exact live round score for t1 vs t2 on activeMap
        var r1: Int? = null
        var r2: Int? = null
        var sideDetail = ""
        val mapTeams = activeMap?.get("teams")?.jsonArray
        if (mapTeams != null && mapTeams.size >= 2) {
            val mt1 = mapTeams[0].jsonObject
            val mt2 = mapTeams[1].jsonObject
            val ct1 = mt1["roundsCt"]?.jsonPrimitive?.intOrNull ?: 0
            val tt1 = mt1["roundsT"]?.jsonPrimitive?.intOrNull ?: 0
            val ct2 = mt2["roundsCt"]?.jsonPrimitive?.intOrNull ?: 0
            val tt2 = mt2["roundsT"]?.jsonPrimitive?.intOrNull ?: 0
            val explicit1 = mt1["score"]?.jsonPrimitive?.intOrNull
            val explicit2 = mt2["score"]?.jsonPrimitive?.intOrNull
            r1 = explicit1 ?: (ct1 + tt1).takeIf { it > 0 || (ct2 + tt2) > 0 }
            r2 = explicit2 ?: (ct2 + tt2).takeIf { it > 0 || (ct1 + tt1) > 0 }
            if (r1 != null && r2 != null) {
                val side1 = when {
                    tt1 > 0 && ct1 == 0 -> "Attack"
                    ct1 > 0 && tt1 == 0 -> "Defense"
                    else -> ""
                }
                val side2 = when {
                    tt2 > 0 && ct2 == 0 -> "Attack"
                    ct2 > 0 && tt2 == 0 -> "Defense"
                    else -> ""
                }
                if (side1.isNotBlank() && side2.isNotBlank()) {
                    sideDetail = "$t1 $side1 / $t2 $side2"
                }
            }
        }
        // Cross-check against latest round entry if map team totals were null
        val latestRound = activeMap?.get("rounds")?.jsonArray?.lastOrNull()?.jsonObject
        val latestRoundScore = latestRound?.get("score")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val scoreLine = when {
            r1 != null && r2 != null -> "$t1 $r1 - $r2 $t2"
            latestRoundScore.isNotBlank() -> "$t1 vs $t2 ($latestRoundScore)"
            series1 != null && series2 != null -> "$t1 $series1 - $series2 $t2"
            else -> "$t1 vs $t2"
        }

        val mapPart = if (mapName.isNotBlank()) "on $mapName" else ""
        val seriesPart = if (series1 != null && series2 != null && !format.equals("Bo1", ignoreCase = true) && (series1 > 0 || series2 > 0)) {
            "Series $series1-$series2"
        } else {
            ""
        }
        val eventPart = listOf(eventName, seriesStage, format).filter { it.isNotBlank() }.joinToString(" — ")
        return listOf("LIVE: $scoreLine $mapPart".trim(), seriesPart, sideDetail, eventPart)
            .filter { it.isNotBlank() }
            .joinToString(" | ")
    }

    private fun sumMapRounds(mapObj: JsonObject): Int {
        val mts = mapObj["teams"]?.jsonArray ?: return 0
        var total = 0
        for (el in mts) {
            val o = el as? JsonObject ?: continue
            total += (o["roundsCt"]?.jsonPrimitive?.intOrNull ?: 0) + (o["roundsT"]?.jsonPrimitive?.intOrNull ?: 0)
        }
        return total
    }

    private fun summarizeLiveSegmentFallback(obj: JsonObject): String {
        val teamsArr = obj["teams"]?.jsonArray
        val team1 = obj["team1"]?.jsonPrimitive?.contentOrNull
            ?: teamsArr?.getOrNull(0)?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            ?: "TBD"
        val team2 = obj["team2"]?.jsonPrimitive?.contentOrNull
            ?: teamsArr?.getOrNull(1)?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
            ?: "TBD"

        val ct1 = obj["team1_round_ct"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val t1 = obj["team1_round_t"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val ct2 = obj["team2_round_ct"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val t2 = obj["team2_round_t"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val r1 = if (ct1 != null || t1 != null) (ct1 ?: 0) + (t1 ?: 0) else teamsArr?.getOrNull(0)?.jsonObject?.get("score")?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val r2 = if (ct2 != null || t2 != null) (ct2 ?: 0) + (t2 ?: 0) else teamsArr?.getOrNull(1)?.jsonObject?.get("score")?.jsonPrimitive?.contentOrNull?.toIntOrNull()

        val s1 = obj["score1"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val s2 = obj["score2"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        val currentMap = obj["current_map"]?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() && !it.equals("Unknown", ignoreCase = true) }
            .orEmpty()
        val event = obj["match_event"]?.jsonPrimitive?.contentOrNull
            ?: obj["tournament"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val series = obj["match_series"]?.jsonPrimitive?.contentOrNull
            ?: obj["event"]?.jsonPrimitive?.contentOrNull
            ?: ""

        val scorePart = when {
            r1 != null && r2 != null -> "$team1 $r1 - $r2 $team2"
            s1 != null && s2 != null -> "$team1 $s1 - $s2 $team2"
            else -> "$team1 vs $team2"
        }
        val mapPart = if (currentMap.isNotBlank()) "on $currentMap" else ""
        val seriesPart = if (s1 != null && s2 != null && (s1 > 0 || s2 > 0) && (r1 != null || r2 != null)) "Series $s1-$s2" else ""
        val eventPart = listOf(event, series).filter { it.isNotBlank() }.joinToString(" — ")
        return listOf("LIVE: $scorePart $mapPart".trim(), seriesPart, eventPart)
            .filter { it.isNotBlank() }
            .joinToString(" | ")
    }

    private fun extractSearchableMatchText(obj: JsonObject): String = buildString {
        append(obj["team1"]?.jsonPrimitive?.contentOrNull.orEmpty()).append(' ')
        append(obj["team2"]?.jsonPrimitive?.contentOrNull.orEmpty()).append(' ')
        obj["teams"]?.jsonArray?.forEach { el ->
            append((el as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()).append(' ')
        }
        append(obj["match_event"]?.jsonPrimitive?.contentOrNull.orEmpty()).append(' ')
        append(obj["tournament"]?.jsonPrimitive?.contentOrNull.orEmpty()).append(' ')
        append(obj["match_series"]?.jsonPrimitive?.contentOrNull.orEmpty())
    }

    private fun matchesTeamFilter(searchableText: String, teamFilter: String): Boolean {
        val raw = teamFilter.trim().lowercase()
        if (raw.isEmpty()) return true
        val lower = searchableText.lowercase()
        if (lower.contains(raw)) return true
        // Support matchup queries like "ENVY vs LOUD" or "Paper Rex, Sentinels"
        val tokens = raw.split(Regex("""\s+(?:vs\.?|v\.?|and)\s+|[,/]"""))
            .map { it.trim() }
            .filter { it.length >= 2 }
        return tokens.isNotEmpty() && tokens.any { lower.contains(it) }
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
            val lines = matchArray.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val summary = summarizeMatchObject(obj)
                if (matchesTeamFilter(summary, teamFilter)) summary else null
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
        private const val LIVE_MATCH_CACHE_TTL_MS = 15_000L
        private const val SNAPSHOT_CACHE_TTL_MS = 30_000L
        private const val CACHE_TTL_MS = 120_000L
        const val DEFAULT_PUBLIC_LIVE_URL = "https://vlrggapi.vercel.app/match?q=live_score"
        const val DEFAULT_LIVE_DETAIL_BASE_URL = "https://vlr.orlandomm.net/api/v1/matches"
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
