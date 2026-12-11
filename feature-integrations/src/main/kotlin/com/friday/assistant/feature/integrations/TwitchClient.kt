package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Opt-in Twitch Helix API client.
 * Accepts either a Twitch Client ID + OAuth Access Token OR Client ID + Client Secret
 * (automatically exchanging Client Credentials at id.twitch.tv/oauth2/token when needed).
 * Never embeds Twitch credentials in the APK and never fakes stream statuses.
 */
class TwitchClient(
    private val clientIdProvider: () -> String?,
    private val accessTokenProvider: () -> String?,
    private val baseUrl: String = "https://api.twitch.tv/helix",
    private val oauthTokenUrl: String = "https://id.twitch.tv/oauth2/token",
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cachedAppToken: String? = null

    @Volatile
    private var cachedTokenKeyHash: Int = 0

    suspend fun testConnection(): Result<String> = checkStreamOrTopLive("").map { summary ->
        val firstLine = summary.lineSequence().drop(1).firstOrNull()?.removePrefix("- ") ?: "Connected"
        "Twitch Helix connected! Live right now: $firstLine"
    }

    suspend fun checkStreamOrTopLive(channelLogin: String = "", gameName: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val clientId = clientIdProvider()?.trim().orEmpty()
        val rawTokenOrSecret = accessTokenProvider()?.trim().orEmpty()
        if (clientId.isEmpty() || rawTokenOrSecret.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Twitch credentials are not configured. Enter your Twitch Client ID and Client Secret (or OAuth Token) in Settings -> Voice & AI.",
                ),
            )
        }

        val credHash = (clientId + ":" + rawTokenOrSecret).hashCode()
        if (cachedTokenKeyHash != credHash) {
            cachedAppToken = null
            cachedTokenKeyHash = credHash
        }

        val initialToken = cachedAppToken ?: rawTokenOrSecret
        val firstAttempt = queryStreams(clientId, initialToken, channelLogin, gameName)

        // If Twitch returns HTTP 401, the user likely entered a Twitch Client Secret (or an expired token).
        // Attempt an automatic OAuth2 client_credentials exchange and retry seamlessly!
        if (firstAttempt.isUnauthorized) {
            val minted = exchangeClientCredentials(clientId, rawTokenOrSecret)
            if (minted != null) {
                cachedAppToken = minted
                val retry = queryStreams(clientId, minted, channelLogin, gameName)
                return@withContext retry.toResult()
            }
            return@withContext Result.failure(
                IllegalStateException(
                    "Twitch rejected the token/secret (HTTP 401 — expired or invalid). Click 'New Secret' on your Twitch Console app and paste the Client Secret in Settings -> Voice & AI.",
                ),
            )
        }

        firstAttempt.toResult()
    }

    private data class StreamsOutcome(
        val summary: String? = null,
        val error: Throwable? = null,
        val isUnauthorized: Boolean = false,
    ) {
        fun toResult(): Result<String> =
            if (summary != null) Result.success(summary)
            else Result.failure(error ?: IllegalStateException("Twitch query failed."))
    }

    private fun queryStreams(clientId: String, token: String, channelLogin: String, gameName: String): StreamsOutcome {
        return try {
            val urlBuilder = "${baseUrl.trimEnd('/')}/streams".toHttpUrl().newBuilder()
            val cleanLogin = channelLogin.trim().lowercase()
            val cleanGame = gameName.trim()
            if (cleanLogin.isNotEmpty()) {
                urlBuilder.addQueryParameter("user_login", cleanLogin)
            } else {
                if (cleanGame.isNotEmpty()) {
                    val gameId = lookupGameId(clientId, token, cleanGame)
                    if (gameId != null) {
                        urlBuilder.addQueryParameter("game_id", gameId)
                    }
                }
                urlBuilder.addQueryParameter("first", "5")
            }

            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Client-Id", clientId)
                .header("Authorization", "Bearer $token")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return StreamsOutcome(isUnauthorized = true)
                }
                if (!resp.isSuccessful) {
                    val detail = runCatching {
                        json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    return StreamsOutcome(
                        error = IllegalStateException(
                            "Twitch Helix API returned HTTP ${resp.code}${if (!detail.isNullOrBlank()) ": $detail" else "."}",
                        ),
                    )
                }
                val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty()
                if (data.isEmpty()) {
                    if (cleanLogin.isNotEmpty()) {
                        val searchSummary = searchChannelsFallback(clientId, token, cleanLogin)
                        if (searchSummary != null) return StreamsOutcome(summary = searchSummary)
                        return StreamsOutcome(summary = "Twitch channel '$cleanLogin' is currently offline.")
                    }
                    return StreamsOutcome(summary = "No live streams returned by Twitch.")
                }
                val header = when {
                    cleanLogin.isNotEmpty() -> "Twitch channel is LIVE:"
                    cleanGame.isNotEmpty() -> "Top live Twitch streams for $cleanGame:"
                    else -> "Top live Twitch streams:"
                }
                val text = buildString {
                    appendLine(header)
                    data.take(5).forEach { el ->
                        val obj = el.jsonObject
                        val user = obj["user_name"]?.jsonPrimitive?.contentOrNull ?: "Unknown"
                        val game = obj["game_name"]?.jsonPrimitive?.contentOrNull ?: "Variety"
                        val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().take(90)
                        val viewers = obj["viewer_count"]?.jsonPrimitive?.intOrNull ?: 0
                        appendLine("- $user playing $game ($viewers viewers): $title")
                    }
                }.trim()
                StreamsOutcome(summary = text)
            }
        } catch (t: Throwable) {
            StreamsOutcome(error = t)
        }
    }

    private fun lookupGameId(clientId: String, token: String, gameName: String): String? = runCatching {
        val url = "${baseUrl.trimEnd('/')}/games".toHttpUrl().newBuilder()
            .addQueryParameter("name", gameName)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Client-Id", clientId)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject["data"]
                ?.jsonArray?.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull
        }
    }.getOrNull()

    private fun exchangeClientCredentials(clientId: String, clientSecret: String): String? = runCatching {
        val form = FormBody.Builder()
            .add("client_id", clientId)
            .add("client_secret", clientSecret)
            .add("grant_type", "client_credentials")
            .build()
        val req = Request.Builder()
            .url(oauthTokenUrl)
            .post(form)
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body?.string().orEmpty()
            json.parseToJsonElement(body).jsonObject["access_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun searchChannelsFallback(clientId: String, token: String, query: String): String? = runCatching {
        val searchUrl = "${baseUrl.trimEnd('/')}/search/channels".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("live_only", "true")
            .addQueryParameter("first", "5")
            .build()
        val req = Request.Builder()
            .url(searchUrl)
            .header("Client-Id", clientId)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val data = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject["data"]?.jsonArray.orEmpty()
            if (data.isEmpty()) return null
            buildString {
                appendLine("Live Twitch channels matching '$query':")
                data.take(5).forEach { el ->
                    val obj = el.jsonObject
                    val name = obj["display_name"]?.jsonPrimitive?.contentOrNull ?: "Unknown"
                    val game = obj["game_name"]?.jsonPrimitive?.contentOrNull ?: "Variety"
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().take(80)
                    appendLine("- $name playing $game: $title")
                }
            }.trim()
        }
    }.getOrNull()
}
