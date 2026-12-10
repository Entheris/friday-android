package com.friday.assistant.feature.integrations

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Opt-in Twitch Helix API client.
 * Requires user-provided Client ID and OAuth App/User Access Token stored in encrypted SecretVault.
 * Never embeds Twitch credentials in the APK and never fakes stream statuses.
 */
class TwitchClient(
    private val clientIdProvider: () -> String?,
    private val accessTokenProvider: () -> String?,
    private val baseUrl: String = "https://api.twitch.tv/helix",
    private val httpClient: OkHttpClient = defaultIntegrationHttpClient(),
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun checkStreamOrTopLive(channelLogin: String = ""): Result<String> = withContext(Dispatchers.IO) {
        val clientId = clientIdProvider()?.trim().orEmpty()
        val token = accessTokenProvider()?.trim().orEmpty()
        if (clientId.isEmpty() || token.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Twitch credentials are not configured. Enter your Twitch Client ID and OAuth Access Token in Settings -> Integrations.",
                ),
            )
        }

        runCatching {
            val urlBuilder = "${baseUrl.trimEnd('/')}/streams".toHttpUrl().newBuilder()
            val cleanLogin = channelLogin.trim().lowercase()
            if (cleanLogin.isNotEmpty()) {
                urlBuilder.addQueryParameter("user_login", cleanLogin)
            } else {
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
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Twitch Helix API returned HTTP ${resp.code}.")
                }
                val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray.orEmpty()
                if (data.isEmpty()) {
                    if (cleanLogin.isNotEmpty()) {
                        return@use "Twitch channel '$cleanLogin' is currently offline."
                    }
                    return@use "No live streams returned by Twitch."
                }
                buildString {
                    appendLine(if (cleanLogin.isNotEmpty()) "Twitch channel is LIVE:" else "Top live Twitch streams:")
                    data.take(5).forEach { el ->
                        val obj = el.jsonObject
                        val user = obj["user_name"]?.jsonPrimitive?.contentOrNull ?: "Unknown"
                        val game = obj["game_name"]?.jsonPrimitive?.contentOrNull ?: "Variety"
                        val title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().take(90)
                        val viewers = obj["viewer_count"]?.jsonPrimitive?.intOrNull ?: 0
                        appendLine("- $user playing $game ($viewers viewers): $title")
                    }
                }.trim()
            }
        }
    }
}
