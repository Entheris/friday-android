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
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheLock = Any()
    private val cache = LinkedHashMap<String, Pair<Long, MusicChartSnapshot>>()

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
            fetchKworbSpotifyDaily(code, countryLabel, maxOf(clampedLimit, 15))
        }

        val resolved = primary.recoverCatching { primaryErr ->
            // Automatic fallback so user still gets verified live streaming charts if one host hiccups
            if (wantApple) {
                fetchKworbSpotifyDaily(code, countryLabel, maxOf(clampedLimit, 15)).getOrElse { throw primaryErr }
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

            val (artist, title) = parseArtistAndTitleCell(artistTitleCell)
            if (title.isBlank()) continue

            entries.add(
                MusicChartEntry(
                    rank = rank,
                    title = title,
                    artist = artist.ifBlank { "Unknown artist" },
                    movement = movement,
                    dailyStreams = dailyStreams,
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

    private fun parseArtistAndTitleCell(cellHtml: String): Pair<String, String> {
        // Kworb puts artist links under ../artist/... and song link under ../track/...
        val trackTitle = TRACK_ANCHOR_REGEX.find(cellHtml)?.groupValues?.getOrNull(1)
            ?.let { HtmlSanitizer.cleanHtml(it) }
            .orEmpty()
        val artists = ARTIST_ANCHOR_REGEX.findAll(cellHtml)
            .map { HtmlSanitizer.cleanHtml(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()

        if (trackTitle.isNotBlank() && artists.isNotEmpty()) {
            return artists.joinToString(", ") to trackTitle
        }

        // Fallback: split cleaned "Artist - Title"
        val plain = HtmlSanitizer.cleanHtml(cellHtml)
        val splitIdx = plain.lastIndexOf(" - ")
        return if (splitIdx > 0) {
            plain.substring(0, splitIdx).trim() to plain.substring(splitIdx + 3).trim()
        } else {
            "" to plain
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
        private const val CACHE_TTL_MS = 5 * 60 * 1000L

        private val KWORB_DATE_REGEX = Regex("""Spotify Daily Chart\s*-\s*[^<\-]+-\s*(\d{4}/\d{2}/\d{2})""", RegexOption.IGNORE_CASE)
        private val KWORB_TBODY_REGEX = Regex("""(?is)<table[^>]*id=["']spotifydaily["'][^>]*>.*?<tbody>(.*?)</tbody>""")
        private val TR_REGEX = Regex("""(?is)<tr[^>]*>(.*?)</tr>""")
        private val TD_REGEX = Regex("""(?is)<td[^>]*>(.*?)</td>""")
        private val ARTIST_ANCHOR_REGEX = Regex("""(?is)<a[^>]*href=["'][^"']*artist/[^"']*["'][^>]*>(.*?)</a>""")
        private val TRACK_ANCHOR_REGEX = Regex("""(?is)<a[^>]*href=["'][^"']*track/[^"']*["'][^>]*>(.*?)</a>""")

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
