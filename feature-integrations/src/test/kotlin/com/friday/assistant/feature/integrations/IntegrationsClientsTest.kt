package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.CustomWebhookTool
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationsClientsTest {

    @Test
    fun `world monitor client parses rss feed cleanly`() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0">
              <channel>
                <title>Test World Feed</title>
                <item>
                  <title>Artemis II Mission Advances</title>
                  <description><![CDATA[<p>Lunar flyby preparations continue cleanly.</p>]]></description>
                  <link>https://nasa.gov/artemis</link>
                  <pubDate>Thu, 10 Dec 2026 12:00:00 GMT</pubDate>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val client = WorldMonitorClient()
        val items = client.parseFeedXml(rss.toByteArray(), "https://www.nasa.gov/rss/breaking.rss", 5)
        assertEquals(1, items.size)
        assertEquals("Artemis II Mission Advances", items.single().title)
        assertEquals("Space & Science", items.single().category)
        assertEquals("NASA", items.single().source)
        assertTrue(items.single().summary.contains("Lunar flyby"))

        val phItems = client.parseFeedXml(rss.toByteArray(), "https://data.gmanetwork.com/gno/rss/news/feed.xml", 5)
        assertEquals("Philippines", phItems.single().category)
        assertEquals("GMA News", phItems.single().source)
    }

    @Test
    fun `twitch and valorant clients report honest unconfigured states`() = runTest {
        val twitch = TwitchClient(clientIdProvider = { null }, accessTokenProvider = { null })
        val twitchRes = twitch.checkStreamOrTopLive("shroud")
        assertTrue(twitchRes.isFailure)
        assertTrue(twitchRes.exceptionOrNull()?.message.orEmpty().contains("not configured", ignoreCase = true))

        val valClient = ValorantEsportsClient(endpointUrlProvider = { "" }, apiKeyProvider = { null })
        val valRes = valClient.fetchMatches("Sentinels")
        assertTrue(valRes.isFailure)
        assertTrue(valRes.exceptionOrNull()?.message.orEmpty().contains("not configured", ignoreCase = true))

        assertEquals(
            "https://api.henrikdev.xyz/valorant/v1/esports/schedule",
            ValorantEsportsClient.normalizeEndpointUrl("https://henrikdev.xyz/"),
        )
    }

    @Test
    fun `custom webhook client substitutes template input and sends POST`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"lights":"warm"}"""))
        server.start()
        try {
            val client = CustomWebhookClient()
            val hook = CustomWebhookTool(
                name = "desk_lights",
                description = "Control lights",
                url = server.url("/api/lights").toString(),
                method = "POST",
                bodyTemplate = """{"mode":"{{input}}"}""",
            )
            val result = client.execute(hook, "warm")
            assertTrue(result.isSuccess)
            val req = server.takeRequest()
            assertEquals("POST", req.method)
            assertEquals("""{"mode":"warm"}""", req.body.readUtf8())
        } finally {
            server.shutdown()
        }
    }
}
