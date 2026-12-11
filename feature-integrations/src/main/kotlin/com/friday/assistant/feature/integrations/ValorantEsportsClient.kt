package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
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

/**
 * Opt-in Valorant Esports adapter.
 * Connects to the user's configured esports JSON endpoint first (HenrikDev API, PandaScore, or custom VLR mirrors)
 * and gracefully falls back to the open live VLR esports schedule/results feed if no custom API key is configured.
 * Never fabricates live scores or schedules.
 */
class ValorantEsportsClient(
    private val endpointUrlProvider: () -> String,
    private val apiKeyProvider: () -> String?,
    private val publicUpcomingFallbackUrl: String = DEFAULT_PUBLIC_UPCOMING_URL,
    private val publicResultsFallbackUrl: String = DEFAULT_PUBLIC_RESULTS_URL,
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchMatches(teamFilter: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val rawUrl = endpointUrlProvider().trim()
        val apiKey = apiKeyProvider()?.trim().orEmpty()

        // 1. Try user-configured endpoint first when present (and has a key if HenrikDev requires one)
        if (rawUrl.isNotEmpty()) {
            val url = normalizeEndpointUrl(rawUrl)
            if (!url.startsWith("https://") && !url.startsWith("http://")) {
                return@withContext Result.failure(IllegalArgumentException("Valorant endpoint must start with http:// or https://"))
            }
            val customResult = fetchSingleEndpoint(url, apiKey, teamFilter)
            if (customResult.isSuccess) {
                return@withContext customResult
            }
            // If no public fallback is configured (e.g. unit test checking custom error), surface exact custom error
            if (publicUpcomingFallbackUrl.isBlank()) {
                return@withContext customResult
            }
        }

        // 2. Open live VLR esports fallback (upcoming + recent results, zero API key needed)
        if (publicUpcomingFallbackUrl.isBlank()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Valorant esports feed URL is not configured yet. Add your esports API endpoint in Settings -> Voice & AI.",
                ),
            )
        }

        val sections = mutableListOf<String>()
        fetchSingleEndpoint(publicUpcomingFallbackUrl, "", teamFilter).getOrNull()?.let {
            if (!it.contains("no Valorant matches", ignoreCase = true)) {
                sections.add("Upcoming Valorant Matches:\n$it")
            }
        }
        if (publicResultsFallbackUrl.isNotBlank()) {
            fetchSingleEndpoint(publicResultsFallbackUrl, "", teamFilter).getOrNull()?.let {
                if (!it.contains("no Valorant matches", ignoreCase = true)) {
                    sections.add("Recent Valorant Results:\n$it")
                }
            }
        }

        if (sections.isEmpty()) {
            Result.failure(
                IllegalStateException(
                    if (teamFilter.isNotBlank()) {
                        "No live or recent Valorant matches found matching '$teamFilter'."
                    } else {
                        "Could not retrieve live Valorant matches right now."
                    },
                ),
            )
        } else {
            Result.success(sections.joinToString("\n\n"))
        }
    }

    private fun fetchSingleEndpoint(url: String, apiKey: String, teamFilter: String): Result<String> = runCatching {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "FRIDAY-Android-Assistant/1.3")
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
        // HenrikDev v1 esports schedule shape: { date, state, league: { name }, match: { teams: [{ name, game_wins }] } }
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
        const val DEFAULT_PUBLIC_UPCOMING_URL = "https://vlrggapi.vercel.app/match?q=upcoming"
        const val DEFAULT_PUBLIC_RESULTS_URL = "https://vlrggapi.vercel.app/match?q=results"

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
