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
 * Connects to a user-configured esports JSON endpoint (with native normalization & parsing for HenrikDev API,
 * PandaScore, or custom VLR JSON mirrors) using an optional encrypted API key from SecretVault.
 * Never fabricates live scores or schedules.
 */
class ValorantEsportsClient(
    private val endpointUrlProvider: () -> String,
    private val apiKeyProvider: () -> String?,
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun fetchMatches(teamFilter: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val rawUrl = endpointUrlProvider().trim()
        if (rawUrl.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Valorant esports feed URL is not configured yet. Add your esports API endpoint (e.g., https://api.henrikdev.xyz/valorant/v1/esports/schedule) and API key in Settings -> Voice & AI.",
                ),
            )
        }
        val url = normalizeEndpointUrl(rawUrl)
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return@withContext Result.failure(IllegalArgumentException("Valorant endpoint must start with http:// or https://"))
        }

        runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
            val apiKey = apiKeyProvider()?.trim().orEmpty()
            if (apiKey.isNotEmpty()) {
                if (url.contains("henrikdev.xyz", ignoreCase = true)) {
                    // HenrikDev expects raw `Authorization: <api_key>`
                    reqBuilder.header("Authorization", apiKey)
                } else {
                    reqBuilder.header("Authorization", "Bearer $apiKey")
                }
            }

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Valorant esports endpoint returned HTTP ${resp.code}.")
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
                }.take(8)

                if (lines.isEmpty()) {
                    "No Valorant matches matched '$teamFilter'."
                } else {
                    "Valorant Esports matches:\n" + lines.joinToString("\n") { "- $it" }
                }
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
