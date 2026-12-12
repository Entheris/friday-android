package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.FreshnessTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

data class MusicChartEntry(
    val rank: Int,
    val title: String,
    val artist: String,
    val movement: String = "",
    val dailyStreams: String = "",
    val spotifyTrackId: String = "",
)

data class SpotifyTrackMatch(
    val trackId: String,
    val title: String,
    val artist: String,
    val source: String,
)

data class MusicChartSnapshot(
    val platformLabel: String,
    val countryLabel: String,
    val chartDateLabel: String,
    val chartDateIso: String = "",
    val entries: List<MusicChartEntry>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
) {
    fun toBriefingText(maxItems: Int = 10): String = buildString {
        val dateSuffix = if (chartDateLabel.isNotBlank()) " — Chart date: $chartDateLabel" else ""
        appendLine("$platformLabel ($countryLabel$dateSuffix):")
        entries.take(maxItems.coerceIn(1, 25)).forEach { item ->
            val streamPart = if (item.dailyStreams.isNotBlank()) " — ${item.dailyStreams} daily streams" else ""
            val movePart = if (item.movement.isNotBlank() && item.movement != "=") " (${item.movement})" else ""
            appendLine("${item.rank}. ${item.title} by ${item.artist}$streamPart$movePart")
        }
    }.trim()
}

/**
 * Zero-API-key live music charts client:
 * - Primary: Spotify Daily Top Songs charts by country (Philippines, Global, US, JP, KR, UK, etc.) via Kworb daily tracker.
 * - Companion / Fallback: Apple Music Most-Played Songs RSS JSON feed.
 */
class MusicChartsClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val kworbBaseUrl: String = DEFAULT_KWORB_BASE_URL,
    private val appleMusicBaseUrl: String = DEFAULT_APPLE_MUSIC_BASE_URL,
    private val ddgLiteBaseUrl: String = DEFAULT_DDG_LITE_BASE_URL,
    private val spotifyOembedBaseUrl: String = DEFAULT_SPOTIFY_OEMBED_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheLock = Any()
    private val cache = LinkedHashMap<String, Pair<Long, MusicChartSnapshot>>()
    private val catalogLock = Any()
    private var cachedTotalsCatalog: Pair<Long, List<SpotifyTrackMatch>>? = null

    suspend fun fetchTopSongs(
        country: String = "ph",
        platform: String = "spotify",
        limit: Int = 10,
        forceRefresh: Boolean = false,
    ): Result<MusicChartSnapshot> = withContext(Dispatchers.IO) {
        val (code, countryLabel) = resolveCountry(country)
        val clampedLimit = limit.coerceIn(1, 25)
        val wantApple = platform.contains("apple", ignoreCase = true)
        val cacheKey = "${if (wantApple) "apple" else "spotify"}:$code"

        if (!forceRefresh) {
            synchronized(cacheLock) {
                val cached = cache[cacheKey]
                if (cached != null && (System.currentTimeMillis() - cached.first) < CACHE_TTL_MS &&
                    cached.second.entries.size >= clampedLimit
                ) {
                    return@withContext Result.success(
                        cached.second.copy(entries = cached.second.entries.take(clampedLimit)),
                    )
                }
            }
        }

        val primary = if (wantApple) {
            fetchAppleMusicTopSongs(code, countryLabel, maxOf(clampedLimit, 15))
        } else {
            // Parse and cache full top-200 Kworb table so Spotify autoplay resolution reuses it at zero extra network cost
            fetchKworbSpotifyDaily(code, countryLabel, 200)
        }

        val resolved = primary.recoverCatching { primaryErr ->
            // Automatic fallback so user still gets verified live streaming charts if one host hiccups
            if (wantApple) {
                fetchKworbSpotifyDaily(code, countryLabel, 200).getOrElse { throw primaryErr }
            } else {
                fetchAppleMusicTopSongs(code, countryLabel, maxOf(clampedLimit, 15)).getOrElse { throw primaryErr }
            }
        }

        resolved.map { snap ->
            synchronized(cacheLock) {
                if (cache.size >= 12) {
                    cache.remove(cache.keys.first())
                }
                cache[cacheKey] = System.currentTimeMillis() to snap
            }
            snap.copy(entries = snap.entries.take(clampedLimit))
        }
    }

    private fun fetchKworbSpotifyDaily(
        countryCode: String,
        countryLabel: String,
        limit: Int,
    ): Result<MusicChartSnapshot> = runCatching {
        val url = "${kworbBaseUrl.trimEnd('/')}/spotify/country/${countryCode}_daily.html"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) FRIDAY-Assistant/1.8")
            .header("Accept", "text/html,application/xhtml+xml")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Spotify daily chart host returned HTTP ${resp.code}.")
            }
            val html = resp.body?.string().orEmpty()
            parseKworbSpotifyHtml(html, countryLabel, limit)
        }
    }

    private fun fetchAppleMusicTopSongs(
        countryCode: String,
        countryLabel: String,
        limit: Int,
    ): Result<MusicChartSnapshot> = runCatching {
        val appleCountry = if (countryCode == "global") "us" else countryCode
        val displayRegion = if (countryCode == "global") "Global / US" else countryLabel
        val url = "${appleMusicBaseUrl.trimEnd('/')}/api/v2/$appleCountry/music/most-played/${limit.coerceIn(5, 25)}/songs.json"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "FRIDAY-Assistant/1.8")
            .header("Accept", "application/json")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Apple Music chart host returned HTTP ${resp.code}.")
            }
            val body = resp.body?.string().orEmpty()
            parseAppleMusicJson(body, displayRegion, limit)
        }
    }

    internal fun parseKworbSpotifyHtml(
        html: String,
        countryLabel: String,
        limit: Int = 15,
    ): MusicChartSnapshot {
        val dateMatch = KWORB_DATE_REGEX.find(html)
        val rawYmd = dateMatch?.groupValues?.getOrNull(1).orEmpty()
        val (chartDateLabel, chartDateIso) = formatKworbDate(rawYmd)

        val tableBody = KWORB_TBODY_REGEX.find(html)?.groupValues?.getOrNull(1) ?: html
        val entries = mutableListOf<MusicChartEntry>()

        for (rowMatch in TR_REGEX.findAll(tableBody)) {
            if (entries.size >= limit) break
            val rowHtml = rowMatch.groupValues[1]
            val cells = TD_REGEX.findAll(rowHtml).map { it.groupValues[1] }.toList()
            if (cells.size < 7) continue

            val rank = HtmlSanitizer.cleanHtml(cells[0]).toIntOrNull() ?: continue
            val movement = HtmlSanitizer.cleanHtml(cells[1])
            val artistTitleCell = cells[2]
            val dailyStreams = HtmlSanitizer.cleanHtml(cells[6])

            val (artist, title, trackId) = parseArtistAndTitleCell(artistTitleCell)
            if (title.isBlank()) continue

            entries.add(
                MusicChartEntry(
                    rank = rank,
                    title = title,
                    artist = artist.ifBlank { "Unknown artist" },
                    movement = movement,
                    dailyStreams = dailyStreams,
                    spotifyTrackId = trackId,
                ),
            )
        }

        if (entries.isEmpty()) {
            throw IllegalStateException("Could not parse Spotify daily chart rows for $countryLabel.")
        }

        return MusicChartSnapshot(
            platformLabel = "Spotify Daily Top Songs",
            countryLabel = countryLabel,
            chartDateLabel = chartDateLabel,
            chartDateIso = chartDateIso,
            entries = entries,
        )
    }

    internal fun parseAppleMusicJson(
        body: String,
        countryLabel: String,
        limit: Int = 15,
    ): MusicChartSnapshot {
        val root = json.parseToJsonElement(body).jsonObject
        val feed = root["feed"]?.jsonObject ?: throw IllegalStateException("Missing Apple Music feed payload.")
        val updatedRaw = feed["updated"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val updatedTs = FreshnessTimeFormatter.parseToEpochMillis(updatedRaw)
        val updatedLabel = FreshnessTimeFormatter.formatRelativeAgo(updatedTs)
            .ifBlank { updatedRaw.take(25) }

        val results = feed["results"]?.jsonArray.orEmpty()
        val entries = results.take(limit).mapIndexedNotNull { idx, el ->
            val obj = el.jsonObject
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val artist = obj["artistName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (title.isEmpty()) {
                null
            } else {
                MusicChartEntry(
                    rank = idx + 1,
                    title = title,
                    artist = artist.ifBlank { "Unknown artist" },
                )
            }
        }

        if (entries.isEmpty()) {
            throw IllegalStateException("Apple Music chart returned no songs for $countryLabel.")
        }

        return MusicChartSnapshot(
            platformLabel = "Apple Music Top Songs",
            countryLabel = countryLabel,
            chartDateLabel = updatedLabel,
            entries = entries,
        )
    }

    /**
     * Resolves a natural song query (e.g. "Multo", "Alice by GDEE", "Bohemian Rhapsody") to an exact
     * 22-character Spotify Track ID so Android Spotify can directly autoplay via `spotify:track:<id>:play`.
     *
     * Tier 1: Live PH + Global Daily Charts (~400 tracks, ~150ms, cached)
     * Tier 2: Historical PH Spotify Totals Catalog (~6,300+ OPM/Pop/Global tracks, cached 30m)
     * Tier 3: Clean DuckDuckGo Lite + Spotify oEmbed verification for deep cuts
     */
    suspend fun resolveSpotifyTrack(rawQuery: String): SpotifyTrackMatch? = withContext(Dispatchers.IO) {
        val cleaned = rawQuery.trim().trimEnd('.', '!', '?')
        if (cleaned.isEmpty()) return@withContext null

        val (queryTitle, queryArtist) = splitQueryTitleAndArtist(cleaned)

        // Tier 1: Live Top 200 PH + Top 200 Global daily charts (fast ~86KB each, cached)
        val tier1Candidates = mutableListOf<SpotifyTrackMatch>()
        for (cc in listOf("ph", "global")) {
            val snap = getCachedOrFetchDailyFull(cc) ?: continue
            snap.entries.forEach { e ->
                if (e.spotifyTrackId.length == 22) {
                    tier1Candidates.add(
                        SpotifyTrackMatch(
                            trackId = e.spotifyTrackId,
                            title = e.title,
                            artist = e.artist,
                            source = "spotify-$cc-daily",
                        ),
                    )
                }
            }
        }
        val bestTier1 = pickBestTrackMatch(queryTitle, queryArtist, cleaned, tier1Candidates)
        if (bestTier1 != null && bestTier1.second >= 95) {
            return@withContext bestTier1.first
        }

        // Tier 2: Extended historical PH Spotify catalog (~6,300+ OPM + Global hits, cached 30m)
        val totalsCatalog = fetchOrLoadTotalsCatalog()
        val bestTier2 = pickBestTrackMatch(queryTitle, queryArtist, cleaned, totalsCatalog)
        val bestKworb = listOfNotNull(bestTier1, bestTier2).maxByOrNull { it.second }
        if (bestKworb != null && bestKworb.second >= 75) {
            return@withContext bestKworb.first
        }

        // Tier 3: Public web lookup + official Spotify oEmbed confirmation for rare deep cuts
        lookupViaDdgAndOembed(cleaned)?.let { return@withContext it }

        // If we had a weaker catalog candidate (e.g. partial title match >= 55), still use it cleanly
        bestKworb?.takeIf { it.second >= 55 }?.first
    }

    private fun getCachedOrFetchDailyFull(countryCode: String): MusicChartSnapshot? {
        val cacheKey = "spotify:$countryCode"
        synchronized(cacheLock) {
            val cached = cache[cacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.first) < CACHE_TTL_MS) {
                return cached.second
            }
        }
        val (_, label) = resolveCountry(countryCode)
        val fetched = fetchKworbSpotifyDaily(countryCode, label, 200).getOrNull() ?: return null
        synchronized(cacheLock) {
            if (cache.size >= 12) cache.remove(cache.keys.first())
            cache[cacheKey] = System.currentTimeMillis() to fetched
        }
        return fetched
    }

    private fun fetchOrLoadTotalsCatalog(): List<SpotifyTrackMatch> {
        synchronized(catalogLock) {
            val cached = cachedTotalsCatalog
            if (cached != null && (System.currentTimeMillis() - cached.first) < CATALOG_CACHE_TTL_MS) {
                return cached.second
            }
        }
        val url = "${kworbBaseUrl.trimEnd('/')}/spotify/country/ph_daily_totals.html"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) FRIDAY-Assistant/1.8")
            .header("Accept", "text/html")
            .get()
            .build()

        val parsed = runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val html = resp.body?.string().orEmpty()
                parseKworbCatalogLinks(html)
            }
        }.getOrDefault(emptyList())

        if (parsed.isNotEmpty()) {
            synchronized(catalogLock) {
                cachedTotalsCatalog = System.currentTimeMillis() to parsed
            }
        }
        return parsed
    }

    internal fun parseKworbCatalogLinks(html: String): List<SpotifyTrackMatch> {
        val out = ArrayList<SpotifyTrackMatch>(2048)
        for (m in CATALOG_DIV_REGEX.findAll(html)) {
            val divHtml = m.groupValues[1]
            val (artist, title, trackId) = parseArtistAndTitleCell(divHtml)
            if (trackId.length == 22 && title.isNotBlank()) {
                out.add(
                    SpotifyTrackMatch(
                        trackId = trackId,
                        title = title,
                        artist = artist.ifBlank { "Unknown artist" },
                        source = "spotify-catalog",
                    ),
                )
            }
        }
        return out
    }

    private fun lookupViaDdgAndOembed(query: String): SpotifyTrackMatch? {
        if (ddgLiteBaseUrl.isBlank()) return null
        return runCatching {
            val encoded = java.net.URLEncoder.encode("site:open.spotify.com/track $query", "UTF-8")
            val req = Request.Builder()
                .url("${ddgLiteBaseUrl.trimEnd('/')}/lite/?q=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                .get()
                .build()
            val trackId = httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                SPOTIFY_WEB_TRACK_REGEX.find(body)?.groupValues?.getOrNull(1)
            } ?: return@runCatching null

            // Validate track ID & pull clean title via official public Spotify oEmbed
            val oembedUrl = "${spotifyOembedBaseUrl.trimEnd('/')}/oembed?url=https://open.spotify.com/track/$trackId"
            val oeReq = Request.Builder().url(oembedUrl).get().build()
            val title = httpClient.newCall(oeReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use query
                val body = resp.body?.string().orEmpty()
                runCatching {
                    json.parseToJsonElement(body).jsonObject["title"]?.jsonPrimitive?.contentOrNull?.trim()
                }.getOrNull().orEmpty().ifBlank { query }
            }
            SpotifyTrackMatch(trackId = trackId, title = title, artist = "", source = "spotify-oembed")
        }.getOrNull()
    }

    private fun parseArtistAndTitleCell(cellHtml: String): Triple<String, String, String> {
        // Kworb puts artist links under ../artist/... and song link under ../track/<22-char-id>.html
        val trackMatch = TRACK_ANCHOR_REGEX.find(cellHtml)
        val trackId = trackMatch?.groupValues?.getOrNull(1).orEmpty()
        val trackTitle = trackMatch?.groupValues?.getOrNull(2)
            ?.let { HtmlSanitizer.cleanHtml(it) }
            .orEmpty()
        val artists = ARTIST_ANCHOR_REGEX.findAll(cellHtml)
            .map { HtmlSanitizer.cleanHtml(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

        if (trackTitle.isNotBlank() && artists.isNotEmpty()) {
            return Triple(artists.joinToString(", "), trackTitle, trackId)
        }

        // Fallback: split cleaned "Artist - Title"
        val plain = HtmlSanitizer.cleanHtml(cellHtml)
        val splitIdx = plain.lastIndexOf(" - ")
        return if (splitIdx > 0) {
            Triple(plain.substring(0, splitIdx).trim(), plain.substring(splitIdx + 3).trim(), trackId)
        } else {
            Triple("", plain, trackId)
        }
    }

    private fun formatKworbDate(rawYmd: String): Pair<String, String> {
        if (rawYmd.isBlank()) return "" to ""
        return runCatching {
            val parts = rawYmd.split("/")
            val date = LocalDate.of(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
            val iso = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val pretty = date.format(DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US))
            val ms = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val age = FreshnessTimeFormatter.formatRelativeAgo(ms, includeShortDate = false)
            val label = if (age.isNotBlank() && !age.equals("just now", ignoreCase = true) && !age.contains(pretty)) {
                "$pretty · $age"
            } else {
                pretty
            }
            label to iso
        }.getOrDefault(rawYmd to "")
    }

    companion object {
        const val DEFAULT_KWORB_BASE_URL = "https://kworb.net"
        const val DEFAULT_APPLE_MUSIC_BASE_URL = "https://rss.marketingtools.apple.com"
        const val DEFAULT_DDG_LITE_BASE_URL = "https://lite.duckduckgo.com"
        const val DEFAULT_SPOTIFY_OEMBED_BASE_URL = "https://open.spotify.com"
        private const val CACHE_TTL_MS = 5 * 60 * 1000L
        private const val CATALOG_CACHE_TTL_MS = 30 * 60 * 1000L

        private val KWORB_DATE_REGEX = Regex("""Spotify Daily Chart\s*-\s*[^<\-]+-\s*(\d{4}/\d{2}/\d{2})""", RegexOption.IGNORE_CASE)
        private val KWORB_TBODY_REGEX = Regex("""(?is)<table[^>]*id=["']spotifydaily["'][^>]*>.*?<tbody>(.*?)</tbody>""")
        private val TR_REGEX = Regex("""(?is)<tr[^>]*>(.*?)</tr>""")
        private val TD_REGEX = Regex("""(?is)<td[^>]*>(.*?)</td>""")
        private val CATALOG_DIV_REGEX = Regex("""(?is)<div>(<a[^>]*href=["'][^"']*artist/.*?track/[A-Za-z0-9]{22}\.html["'][^>]*>.*?</a>)</div>""")
        private val ARTIST_ANCHOR_REGEX = Regex("""(?is)<a[^>]*href=["'][^"']*artist/[^"']*["'][^>]*>(.*?)</a>""")
        private val TRACK_ANCHOR_REGEX = Regex("""(?is)<a[^>]*href=["'][^"']*track/([A-Za-z0-9]+)\.html["'][^>]*>(.*?)</a>""")
        private val SPOTIFY_WEB_TRACK_REGEX = Regex("""open\.spotify\.com(?:/intl-[a-z]{2})?/track/([A-Za-z0-9]{22})""")
        private val NON_ALNUM_REGEX = Regex("""[^a-z0-9\s]+""")
        private val MULTISPACE_REGEX = Regex("""\s+""")

        internal fun splitQueryTitleAndArtist(query: String): Pair<String, String> {
            val byIdx = query.indexOf(" by ", ignoreCase = true)
            if (byIdx > 0) {
                return query.substring(0, byIdx).trim() to query.substring(byIdx + 4).trim()
            }
            val dashIdx = query.indexOf(" - ")
            if (dashIdx > 0) {
                return query.substring(0, dashIdx).trim() to query.substring(dashIdx + 3).trim()
            }
            return query.trim() to ""
        }

        internal fun pickBestTrackMatch(
            queryTitle: String,
            queryArtist: String,
            fullQuery: String,
            candidates: List<SpotifyTrackMatch>,
        ): Pair<SpotifyTrackMatch, Int>? {
            if (candidates.isEmpty()) return null
            val normQTitle = normalizeTrackText(queryTitle)
            val normQArtist = normalizeTrackText(queryArtist)
            val normFull = normalizeTrackText(fullQuery)
            val fullTokens = normFull.split(' ').filter { it.isNotBlank() }
            if (fullTokens.isEmpty()) return null

            var best: SpotifyTrackMatch? = null
            var bestScore = 0

            for (c in candidates) {
                val cTitle = normalizeTrackText(c.title)
                val cTitleBase = normalizeTrackText(c.title.substringBefore(" (").substringBefore(" - "))
                val cArtist = normalizeTrackText(c.artist)
                val cCombined = "$cTitle $cArtist"

                var score = 0
                if (normQTitle.isNotEmpty()) {
                    when {
                        cTitle == normQTitle || cTitleBase == normQTitle -> score += 110
                        cTitle.startsWith("$normQTitle ") || cTitleBase.startsWith("$normQTitle ") -> score += 85
                        Regex("""\b${Regex.escape(normQTitle)}\b""").containsMatchIn(cTitle) -> {
                            // Penalize extra unrelated words so "Cry" prefers exact "Cry" over "no tears left to cry"
                            val extraWords = (cTitle.split(' ').size - normQTitle.split(' ').size).coerceAtLeast(0)
                            score += (72 - extraWords * 10).coerceAtLeast(35)
                        }
                    }
                }

                if (normQArtist.isNotEmpty()) {
                    when {
                        cArtist == normQArtist -> score += 100
                        cArtist.contains(normQArtist) || normQArtist.contains(cArtist) -> score += 75
                        else -> score -= 35 // User explicitly specified an artist that doesn't match
                    }
                } else if (score == 0) {
                    // Query might be "<title> <artist>" without the word "by" (e.g. "Alice GDEE" or "Multo Cup of Joe")
                    val matchedTokens = fullTokens.count { tok ->
                        Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(cCombined)
                    }
                    if (matchedTokens == fullTokens.size && fullTokens.size >= 2) {
                        val artistOverlap = fullTokens.any { tok -> cArtist.contains(tok) }
                        val titleOverlap = fullTokens.any { tok -> cTitle.contains(tok) }
                        if (artistOverlap && titleOverlap) {
                            score += 125
                        } else {
                            score += 70
                        }
                    } else if (cArtist == normFull) {
                        // User asked "play Cup of Joe on Spotify" -> play their top track directly!
                        score += 95
                    }
                }

                if (score > bestScore) {
                    bestScore = score
                    best = c
                }
            }

            return best?.let { it to bestScore }
        }

        private fun normalizeTrackText(s: String): String =
            MULTISPACE_REGEX.replace(NON_ALNUM_REGEX.replace(s.lowercase(), " "), " ").trim()

        internal fun resolveCountry(raw: String): Pair<String, String> {
            val l = raw.trim().lowercase()
            return when {
                l.isEmpty() || l == "ph" || l.contains("philippine") || l.contains("pinoy") ||
                    l.contains("opm") || l.contains("bacolod") || l.contains("manila") -> "ph" to "Philippines"
                l == "global" || l.contains("world") -> "global" to "Global"
                l == "us" || l == "usa" || l.contains("united states") || l.contains("america") -> "us" to "United States"
                l == "uk" || l == "gb" || l.contains("united kingdom") || l.contains("britain") -> "gb" to "United Kingdom"
                l == "jp" || l.contains("japan") -> "jp" to "Japan"
                l == "kr" || l.contains("korea") || l.contains("kpop") || l.contains("k-pop") -> "kr" to "South Korea"
                l == "au" || l.contains("australia") -> "au" to "Australia"
                l == "ca" || l.contains("canada") -> "ca" to "Canada"
                l == "id" || l.contains("indonesia") -> "id" to "Indonesia"
                l == "sg" || l.contains("singapore") -> "sg" to "Singapore"
                l == "my" || l.contains("malaysia") -> "my" to "Malaysia"
                l == "th" || l.contains("thailand") -> "th" to "Thailand"
                l == "vn" || l.contains("vietnam") -> "vn" to "Vietnam"
                l == "tw" || l.contains("taiwan") -> "tw" to "Taiwan"
                l == "in" || l.contains("india") -> "in" to "India"
                l == "br" || l.contains("brazil") -> "br" to "Brazil"
                l == "de" || l.contains("germany") -> "de" to "Germany"
                l == "fr" || l.contains("france") -> "fr" to "France"
                l == "es" || l.contains("spain") -> "es" to "Spain"
                l == "mx" || l.contains("mexico") -> "mx" to "Mexico"
                l.length == 2 && l.all { it.isLetter() } -> l to l.uppercase()
                else -> "ph" to "Philippines"
            }
        }

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(7, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }
}
