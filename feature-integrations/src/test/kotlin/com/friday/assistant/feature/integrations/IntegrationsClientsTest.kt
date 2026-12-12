package com.friday.assistant.feature.integrations

import com.friday.assistant.core.common.CustomWebhookTool
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationsClientsTest {

    @Test
    fun `world monitor client categorizes bacolod negros, philippines, and science feeds`() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0">
              <channel>
                <title>Test Feed</title>
                <item>
                  <title>Bacolod Infrastructure Update</title>
                  <description><![CDATA[<p>City drainage upgrades continue smoothly.</p>]]></description>
                  <link>https://visayandailystar.com/story</link>
                  <pubDate>Thu, 10 Dec 2026 12:00:00 GMT</pubDate>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val client = WorldMonitorClient()

        val vds = client.parseFeedXml(rss.toByteArray(), "https://visayandailystar.com/feed/", 5)
        assertEquals(1, vds.size)
        assertEquals("Bacolod & Negros", vds.single().category)
        assertEquals("Visayan Daily Star", vds.single().source)
        assertTrue(vds.single().summary.contains("City drainage"))

        val digicast = client.parseFeedXml(rss.toByteArray(), "https://digicastnegros.com/feed/", 5)
        assertEquals("Bacolod & Negros", digicast.single().category)
        assertEquals("Digicast Negros", digicast.single().source)

        val phItems = client.parseFeedXml(rss.toByteArray(), "https://data.gmanetwork.com/gno/rss/news/feed.xml", 5)
        assertEquals("Philippines", phItems.single().category)
        assertEquals("GMA News", phItems.single().source)

        val nasa = client.parseFeedXml(rss.toByteArray(), "https://www.nasa.gov/rss/breaking.rss", 5)
        assertEquals("Space & Science", nasa.single().category)
        assertEquals("NASA", nasa.single().source)
    }

    @Test
    fun `web research client combines live google news ph rss and duckduckgo instant answers`() = runTest {
        val server = MockWebServer()
        val gnewsXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0">
              <channel>
                <item>
                  <title>Bacolod City opens new solar streetlights - Visayan Daily Star</title>
                  <pubDate>Fri, 11 Dec 2026 08:00:00 GMT</pubDate>
                  <source>Visayan Daily Star</source>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val ddgJson = """
            {
              "Heading": "Bacolod",
              "AbstractText": "Bacolod is the capital city of Negros Occidental in the Philippines."
            }
        """.trimIndent()

        var sawPhLocale = false
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().startsWith("/rss/search") -> {
                    if (request.path.orEmpty().contains("hl=en-PH&gl=PH")) sawPhLocale = true
                    MockResponse().setResponseCode(200).setBody(gnewsXml)
                }
                request.path.orEmpty().startsWith("/ddg") -> MockResponse().setResponseCode(200).setBody(ddgJson)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = WebResearchClient(
                wikiBaseUrl = server.url("/wiki").toString(),
                googleNewsBaseUrl = server.url("/rss/search").toString(),
                duckDuckGoBaseUrl = server.url("/ddg").toString(),
            )
            val result = client.lookupTopicOrUrl("Bacolod City news")
            assertTrue(result.isSuccess)
            val text = result.getOrThrow()
            assertTrue(text.contains("Bacolod City opens new solar streetlights"))
            assertTrue(text.contains("Visayan Daily Star"))
            assertTrue(text.contains("Negros Occidental"))
            assertTrue("Expected hl=en-PH&gl=PH locale on Google News RSS request", sawPhLocale)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `open meteo client geocodes city with suffix fallback and parses forecast`() = runTest {
        val server = MockWebServer()
        // First geocode for "Bacolod City" returns empty; fallback for "Bacolod" succeeds
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"results":[]}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "results": [{
                    "name": "Bacolod",
                    "admin1": "Western Visayas",
                    "country": "Philippines",
                    "latitude": 10.6765,
                    "longitude": 122.9509
                  }]
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "current": {
                    "temperature_2m": 29.4,
                    "apparent_temperature": 33.1,
                    "relative_humidity_2m": 74,
                    "weather_code": 2,
                    "wind_speed_10m": 11.2
                  },
                  "daily": {
                    "temperature_2m_max": [32.0],
                    "temperature_2m_min": [25.0]
                  }
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val client = OpenMeteoWeatherClient(
                geocodingBaseUrl = server.url("/").toString(),
                forecastBaseUrl = server.url("/").toString(),
            )
            val res = client.fetchByCity("Bacolod City")
            assertTrue(res.isSuccess)
            val report = res.getOrThrow()
            assertEquals("Bacolod, Western Visayas, Philippines", report.locationLabel)
            assertEquals("Partly cloudy", report.condition)
            assertEquals(74, report.humidityPercent)
            assertEquals(32.0, report.todayHighC!!, 0.01)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `twitch client handles live streams, channel search fallback, and auto oauth2 exchange on 401`() = runTest {
        val unconfigured = TwitchClient(clientIdProvider = { null }, accessTokenProvider = { null })
        assertTrue(unconfigured.checkStreamOrTopLive("shroud").exceptionOrNull()?.message.orEmpty().contains("not configured", ignoreCase = true))

        val server = MockWebServer()
        // 1. Exact login empty -> triggers /search/channels?live_only=true fallback
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"display_name":"TenZ","game_name":"VALORANT","title":"Ranked grind"}]}""",
            ),
        )
        // 2. HTTP 401 when user supplied Client Secret -> auto exchanges via POST /oauth2/token -> retry succeeds!
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"Invalid OAuth token"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"access_token":"minted-app-tok","expires_in":5000000}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"user_name":"Tarik","game_name":"VALORANT","title":"VCT Watchparty","viewer_count":42000}]}""",
            ),
        )
        server.start()
        try {
            val client = TwitchClient(
                clientIdProvider = { "client-123" },
                accessTokenProvider = { "client-secret-456" },
                baseUrl = server.url("/helix").toString(),
                oauthTokenUrl = server.url("/oauth2/token").toString(),
            )
            val searchRes = client.checkStreamOrTopLive("tenz")
            assertTrue(searchRes.isSuccess)
            assertTrue(searchRes.getOrThrow().contains("TenZ playing VALORANT"))

            val req1 = server.takeRequest()
            assertEquals("client-123", req1.getHeader("Client-Id"))
            assertEquals("Bearer client-secret-456", req1.getHeader("Authorization"))
            val req2 = server.takeRequest()
            assertTrue(req2.path.orEmpty().contains("/search/channels"))
            assertTrue(req2.path.orEmpty().contains("live_only=true"))

            val autoRefreshed = client.checkStreamOrTopLive("")
            assertTrue("Expected auto OAuth2 exchange success: ${autoRefreshed.exceptionOrNull()}", autoRefreshed.isSuccess)
            assertTrue(autoRefreshed.getOrThrow().contains("Tarik playing VALORANT"))

            server.takeRequest() // 401 streams
            val oauthReq = server.takeRequest()
            assertEquals("/oauth2/token", oauthReq.path)
            assertTrue(oauthReq.body.readUtf8().contains("grant_type=client_credentials"))
            val retryReq = server.takeRequest()
            assertEquals("Bearer minted-app-tok", retryReq.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `valorant client parses henrikdev schedule and falls back to live public vlr feed on 401`() = runTest {
        val unconfigured = ValorantEsportsClient(
            endpointUrlProvider = { "" },
            apiKeyProvider = { null },
            publicLiveFallbackUrl = "",
            liveMatchDetailBaseUrl = "",
            publicUpcomingFallbackUrl = "",
            publicResultsFallbackUrl = "",
            gameVersionUrl = "",
            vlrNewsRssUrl = "",
        )
        assertTrue(unconfigured.fetchMatches("Sentinels").exceptionOrNull()?.message.orEmpty().contains("not configured", ignoreCase = true))

        assertEquals(
            "https://api.henrikdev.xyz/valorant/v1/esports/schedule",
            ValorantEsportsClient.normalizeEndpointUrl("https://henrikdev.xyz/"),
        )

        val server = MockWebServer()
        // 1. Custom HenrikDev success
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "status": 200,
                  "data": [{
                    "state": "completed",
                    "league": { "name": "VCT Pacific" },
                    "match": {
                      "teams": [
                        { "name": "Paper Rex", "game_wins": 2 },
                        { "name": "DRX", "game_wins": 1 }
                      ]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        // 2. Custom HenrikDev returns 401 -> falls back cleanly to public VLR upcoming + results!
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"errors":[{"message":"Invalid API key"}]}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":{"segments":[{"team1":"FNATIC","team2":"G2 Esports","match_event":"Red Bull Home Ground","time_until_match":"20m"}]}}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":{"segments":[{"team1":"Paper Rex","team2":"Gen.G","score1":"2","score2":"1","tournament_name":"VCT Pacific"}]}}""",
            ),
        )
        server.start()
        try {
            val client = ValorantEsportsClient(
                endpointUrlProvider = { server.url("/valorant/v1/esports/schedule").toString() },
                apiKeyProvider = { "HDEV-test-key" },
                publicLiveFallbackUrl = "",
                liveMatchDetailBaseUrl = "",
                publicUpcomingFallbackUrl = server.url("/vlr/upcoming").toString(),
                publicResultsFallbackUrl = server.url("/vlr/results").toString(),
                gameVersionUrl = "",
                vlrNewsRssUrl = "",
            )
            val ok = client.fetchMatches("Paper Rex", focus = "matches")
            assertTrue(ok.isSuccess)
            assertTrue(ok.getOrThrow().contains("Paper Rex 2 - 1 DRX | VCT Pacific | completed"))

            val fallback = client.fetchMatches("", focus = "matches")
            assertTrue("Expected VLR fallback success: ${fallback.exceptionOrNull()}", fallback.isSuccess)
            val text = fallback.getOrThrow()
            assertTrue(text.contains("FNATIC vs G2 Esports"))
            assertTrue(text.contains("Paper Rex 2 - 1 Gen.G"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `valorant client fetches live patch version and vlr news updates without api key`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().contains("/version") -> MockResponse().setResponseCode(200).setBody(
                    """{"status":200,"data":{"version":"10.04.00","branch":"release-10.04","buildDate":"2026-12-10T10:00:00Z"}}""",
                )
                request.path.orEmpty().contains("/rss") -> MockResponse().setResponseCode(200).setBody(
                    """<?xml version="1.0"?><rss version="2.0"><channel><item><title>Valorant Patch 10.04 Agent Balance Changes</title><description>Updated duelist abilities and map fixes.</description><pubDate>Thu, 10 Dec 2026</pubDate></item></channel></rss>""",
                )
                else -> MockResponse().setResponseCode(200).setBody("""{"data":{"segments":[]}}""")
            }
        }
        server.start()
        try {
            val client = ValorantEsportsClient(
                endpointUrlProvider = { "" },
                apiKeyProvider = { null },
                publicLiveFallbackUrl = "",
                liveMatchDetailBaseUrl = "",
                publicUpcomingFallbackUrl = server.url("/upcoming").toString(),
                publicResultsFallbackUrl = "",
                gameVersionUrl = server.url("/version").toString(),
                vlrNewsRssUrl = server.url("/rss").toString(),
            )
            val res = client.fetchMatches(focus = "updates")
            assertTrue(res.isSuccess)
            val body = res.getOrThrow()
            assertTrue(body.contains("v10.04.00"))
            assertTrue(body.contains("Valorant Patch 10.04 Agent Balance Changes"))
            assertTrue(body.contains("Updated duelist abilities"))
            assertTrue(body.contains("web_research"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `gaming community client aggregates steam ph deals, gamerpower free drops, and gaming rss`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().contains("/steam") -> MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "specials": {"items": [{"name":"Cyberpunk 2077","discount_percent":55,"final_price":116955,"currency":"PHP"}]},
                      "top_sellers": {"items": [{"name":"Helldivers 2","discount_percent":20,"final_price":159900,"currency":"PHP"}]}
                    }
                    """.trimIndent(),
                )
                request.path.orEmpty().contains("/giveaways") -> MockResponse().setResponseCode(200).setBody(
                    """[{"title":"Vampire Survivors (PC) Free Giveaway","platforms":"PC, Epic Games Store","worth":"$4.99","type":"Game"}]""",
                )
                request.path.orEmpty().contains("/ign") -> MockResponse().setResponseCode(200).setBody(
                    """<?xml version="1.0"?><rss version="2.0"><channel><item><title>GTA 6 Trailer 2 Breaks Records</title><description>Massive hype.</description></item></channel></rss>""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = GamingCommunityClient(
                steamFeaturedUrl = server.url("/steam").toString(),
                gamerPowerUrl = server.url("/giveaways").toString(),
                gamingRssFeeds = listOf(server.url("/ign").toString()),
            )
            val snap = client.fetchSnapshot()
            assertEquals(1, snap.headlines.size)
            assertEquals("IGN", snap.headlines.single().source)
            assertEquals(1, snap.freeDrops.size)
            assertEquals(2, snap.steamHighlights.size)
            val brief = snap.toBriefingText()
            assertTrue(brief.contains("GTA 6 Trailer 2"))
            assertTrue(brief.contains("Vampire Survivors"))
            assertTrue(brief.contains("Cyberpunk 2077"))
            assertTrue(brief.contains("₱1170"))
        } finally {
            server.shutdown()
        }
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

    @Test
    fun `twitch client resolves game category id before fetching game streams and supports testConnection`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().startsWith("/helix/games") -> MockResponse().setResponseCode(200).setBody(
                    """{"data":[{"id":"516575","name":"VALORANT"}]}""",
                )
                request.path.orEmpty().contains("game_id=516575") -> MockResponse().setResponseCode(200).setBody(
                    """{"data":[{"user_name":"FNS","game_name":"VALORANT","title":"VCT Watchparty","viewer_count":28400}]}""",
                )
                request.path.orEmpty().startsWith("/helix/streams") -> MockResponse().setResponseCode(200).setBody(
                    """{"data":[{"user_name":"Caedrel","game_name":"League of Legends","title":"Live","viewer_count":61000}]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = TwitchClient(
                clientIdProvider = { "cid-1" },
                accessTokenProvider = { "tok-1" },
                baseUrl = server.url("/helix").toString(),
            )
            val gameRes = client.checkStreamOrTopLive(gameName = "VALORANT")
            assertTrue(gameRes.isSuccess)
            assertTrue(gameRes.getOrThrow().contains("FNS playing VALORANT (28400 viewers)"))

            val testRes = client.testConnection()
            assertTrue(testRes.isSuccess)
            assertTrue(testRes.getOrThrow().contains("Twitch Helix connected!"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `html sanitizer decodes numeric and hex entities, strips wordpress trailer, and truncates cleanly at word boundary`() {
        val raw = "<p>Rescue crews helped coastal creatures.&#8230; Officials say it&#8217;s a &ldquo;milestone&#x201D; &amp;#8211; great news.</p> The post Rescue story appeared first on Visayan Daily Star."
        val cleaned = HtmlSanitizer.cleanHtml(raw)
        assertTrue("Expected ellipsis decoded: $cleaned", cleaned.contains("creatures.…"))
        assertTrue("Expected smart apostrophe decoded: $cleaned", cleaned.contains("it’s") || cleaned.contains("it's"))
        assertTrue("Expected no raw entity codes left: $cleaned", !cleaned.contains("&#"))
        assertTrue("Expected WordPress trailer removed: $cleaned", !cleaned.contains("appeared first on"))

        val longSentence = "Provincial authorities inspected the new riverside flood barrier project in Bacolod City ahead of the weekend."
        val truncated = HtmlSanitizer.truncateCleanly(longSentence, 54)
        assertTrue("Should end with clean ellipsis: $truncated", truncated.endsWith("…"))
        assertTrue("Should not cut mid-word 'flood': $truncated", !truncated.endsWith("floo…") && !truncated.endsWith("barri…"))
        assertTrue("Should stay within budget + ellipsis: ${truncated.length}", truncated.length <= 55)
    }

    @Test
    fun `valorant live snapshot parses patch build timestamp and sorts vlr news newest first`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().contains("/version") -> MockResponse().setResponseCode(200).setBody(
                    """{"status":200,"data":{"version":"13.11.00","branch":"release-13.11","buildDate":"2026-11-24T12:00:00Z"}}""",
                )
                request.path.orEmpty().contains("/rss") -> MockResponse().setResponseCode(200).setBody(
                    """<?xml version="1.0"?><rss version="2.0"><channel>
                        <item><title>Older Roster Rumor</title><description>Old summary</description><pubDate>Tue, 08 Dec 2026 08:00:00 GMT</pubDate></item>
                        <item><title>Latest VCT Match Recap</title><description>Fresh summary</description><pubDate>Sat, 12 Dec 2026 10:00:00 GMT</pubDate></item>
                    </channel></rss>""",
                )
                else -> MockResponse().setResponseCode(200).setBody("""{"data":{"segments":[]}}""")
            }
        }
        server.start()
        try {
            val client = ValorantEsportsClient(
                endpointUrlProvider = { "" },
                apiKeyProvider = { null },
                publicLiveFallbackUrl = "",
                liveMatchDetailBaseUrl = "",
                publicUpcomingFallbackUrl = server.url("/upcoming").toString(),
                publicResultsFallbackUrl = "",
                gameVersionUrl = server.url("/version").toString(),
                vlrNewsRssUrl = server.url("/rss").toString(),
            )
            val snap = client.fetchLiveSnapshot(forceRefresh = true).getOrThrow()
            assertEquals("13.11.00", snap.patchVersion)
            assertTrue("Expected patch build timestamp parsed", snap.patchBuildTimestampMs > 0L)
            assertEquals("Latest VCT Match Recap", snap.items.first().title)
            assertTrue(snap.items[0].publishedAtMs > snap.items[1].publishedAtMs)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `music charts client parses kworb spotify philippines daily table and falls back to apple music on 503`() = runTest {
        val kworbHtml = """
            <html><body>
            <span class="pagetitle">Spotify Daily Chart - Philippines - 2026/12/10 | <a href="ph_daily_totals.html">Totals</a></span>
            <table class="sortable" id="spotifydaily"><tbody>
            <tr class="d2"><td class="np">1</td><td class="np">+1</td><td class="text mp"><div><a href="../artist/1.html">GDEE</a> - <a href="../track/a.html">Alice</a></div></td><td>22</td><td>1</td><td>(x1)</td><td>1,424,366</td><td>+67,821</td></tr>
            <tr><td class="np">2</td><td class="np">-1</td><td class="text mp"><div><a href="../artist/2.html">Cup of Joe</a>, <a href="../artist/3.html">Janine</a> - <a href="../track/b.html">Tingin &amp; Multo</a></div></td><td>63</td><td>1</td><td>(x39)</td><td>1,270,435</td><td>-12,000</td></tr>
            </tbody></table>
            </body></html>
        """.trimIndent()

        val appleJson = """
            {
              "feed": {
                "updated": "Sat, 12 Dec 2026 18:33:12 +0000",
                "results": [
                  { "artistName": "Cup of Joe", "name": "Multo" },
                  { "artistName": "Dionela", "name": "Marilag" }
                ]
              }
            }
        """.trimIndent()

        val server = MockWebServer()
        // 1) Primary Spotify Philippines succeeds
        server.enqueue(MockResponse().setResponseCode(200).setBody(kworbHtml))
        // 2) Spotify Global 503 -> automatic Apple Music fallback succeeds
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(200).setBody(appleJson))
        server.start()
        try {
            val client = MusicChartsClient(
                kworbBaseUrl = server.url("/").toString(),
                appleMusicBaseUrl = server.url("/").toString(),
            )
            val phRes = client.fetchTopSongs(country = "philippines", platform = "spotify", limit = 10, forceRefresh = true)
            assertTrue("Expected PH Spotify parse success: ${phRes.exceptionOrNull()}", phRes.isSuccess)
            val phSnap = phRes.getOrThrow()
            assertEquals("Spotify Daily Top Songs", phSnap.platformLabel)
            assertEquals("Philippines", phSnap.countryLabel)
            assertEquals("2026-12-10", phSnap.chartDateIso)
            assertEquals(2, phSnap.entries.size)
            assertEquals("Alice", phSnap.entries[0].title)
            assertEquals("GDEE", phSnap.entries[0].artist)
            assertEquals("1,424,366", phSnap.entries[0].dailyStreams)
            assertEquals("Cup of Joe, Janine", phSnap.entries[1].artist)
            assertEquals("Tingin & Multo", phSnap.entries[1].title)

            val fallbackRes = client.fetchTopSongs(country = "global", platform = "spotify", limit = 5, forceRefresh = true)
            assertTrue("Expected Apple Music fallback success: ${fallbackRes.exceptionOrNull()}", fallbackRes.isSuccess)
            val fbSnap = fallbackRes.getOrThrow()
            assertEquals("Apple Music Top Songs", fbSnap.platformLabel)
            assertEquals("Multo", fbSnap.entries.first().title)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `music charts client resolves exact 22-char spotify track id across daily charts and totals catalog`() = runTest {
        val dailyPhHtml = """
            <html><body>
            <span class="pagetitle">Spotify Daily Chart - Philippines - 2026/12/10</span>
            <table class="sortable" id="spotifydaily"><tbody>
            <tr><td>1</td><td>+1</td><td><div><a href="../artist/2VHxdmlEtPaC9BIWOSTeon.html">GDEE</a> - <a href="../track/4VnWT9DFcirLS1w90neMmM.html">Alice</a></div></td><td>22</td><td>1</td><td>(x1)</td><td>1,424,366</td></tr>
            <tr><td>10</td><td>=</td><td><div><a href="../artist/61nn6nOoLWjVC1ER2qFAvN.html">Cup of Joe</a> - <a href="../track/5tlb0AxuzsMWL2GtEppXGX.html">Multo</a></div></td><td>499</td><td>1</td><td>(x228)</td><td>500,000</td></tr>
            </tbody></table></body></html>
        """.trimIndent()
        val totalsHtml = """
            <html><body><table><tbody>
            <tr><td class="text mp"><div><a href="../artist/1dfeR4HaWDbWqFHLkxsg1d.html">Queen</a> - <a href="../track/4u7EnebtmKWzUH433cf5Qv.html">Bohemian Rhapsody - Remastered 2011</a></div></td><td>100</td></tr>
            <tr><td class="text mp"><div><a href="../artist/66CXWjxzNUsdJxJ2JdwvnR.html">Ariana Grande</a> - <a href="../track/5SxkdsY1ufZzoq9iXceLw9.html">no tears left to cry</a></div></td><td>100</td></tr>
            <tr><td class="text mp"><div><a href="../artist/22wbnEMDvgVIAGdFeek6ET.html">Benson Boone</a> - <a href="../track/1ABcDeFgHiJkLmNoPqRsTu.html">Cry</a></div></td><td>100</td></tr>
            </tbody></table></body></html>
        """.trimIndent()

        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse = when {
                request.path.orEmpty().contains("ph_daily.html") -> MockResponse().setResponseCode(200).setBody(dailyPhHtml)
                request.path.orEmpty().contains("global_daily.html") -> MockResponse().setResponseCode(200).setBody(dailyPhHtml)
                request.path.orEmpty().contains("ph_daily_totals.html") -> MockResponse().setResponseCode(200).setBody(totalsHtml)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = MusicChartsClient(
                kworbBaseUrl = server.url("/").toString(),
                ddgLiteBaseUrl = "",
            )
            val multo = client.resolveSpotifyTrack("Multo")
            assertNotNull("Expected Multo track ID resolved", multo)
            assertEquals("5tlb0AxuzsMWL2GtEppXGX", multo!!.trackId)
            assertEquals("Cup of Joe", multo.artist)

            val bohemian = client.resolveSpotifyTrack("Bohemian Rhapsody")
            assertNotNull("Expected Bohemian Rhapsody resolved from totals catalog", bohemian)
            assertEquals("4u7EnebtmKWzUH433cf5Qv", bohemian!!.trackId)

            // Exact title "Cry" must beat longer partial substring "no tears left to cry"
            val cry = client.resolveSpotifyTrack("Cry")
            assertNotNull(cry)
            assertEquals("1ABcDeFgHiJkLmNoPqRsTu", cry!!.trackId)
            assertEquals("Benson Boone", cry.artist)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `music charts client resolves deep cuts via single-hop fast lookup without blocking on oembed or totals and caches repeats`() = runTest {
        var oembedHits = 0
        var totalsHits = 0
        var ddgHits = 0
        val emptyDaily = """
            <html><body>
            <span class="pagetitle">Spotify Daily Chart - Philippines - 2026/12/12</span>
            <table id="spotifydaily"><tbody>
            <tr><td>1</td><td>=</td><td><div><a href="../artist/1.html">Cup of Joe</a> - <a href="../track/5tlb0AxuzsMWL2GtEppXGX.html">Multo</a></div></td><td>10</td><td>1</td><td>(x1)</td><td>500,000</td></tr>
            </tbody></table></body></html>
        """.trimIndent()
        val ddgHtml = """
            <html><body>
            <a class="result-link" href="https://open.spotify.com/track/60GNcfTVPbKYpdgyYDqUPq">Mr. Loverman - song and lyrics by Ricky Montgomery | Spotify</a>
            </body></html>
        """.trimIndent()

        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.contains("ph_daily.html") || p.contains("global_daily.html") -> MockResponse().setResponseCode(200).setBody(emptyDaily)
                    p.contains("/lite/") -> {
                        ddgHits++
                        MockResponse().setResponseCode(200).setBody(ddgHtml)
                    }
                    p.contains("/oembed") -> {
                        oembedHits++
                        MockResponse().setResponseCode(200).setBody("""{"title":"Mr. Loverman"}""")
                    }
                    p.contains("ph_daily_totals.html") -> {
                        totalsHits++
                        MockResponse().setResponseCode(200).setBody("")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val client = MusicChartsClient(
                kworbBaseUrl = server.url("/").toString(),
                ddgLiteBaseUrl = server.url("/").toString(),
                spotifyOembedBaseUrl = server.url("/").toString(),
            )
            client.warmTopCharts()

            val hit = client.resolveSpotifyTrack("Mr Lover Man")
            assertNotNull(hit)
            assertEquals("60GNcfTVPbKYpdgyYDqUPq", hit!!.trackId)
            assertEquals("Mr. Loverman", hit.title)
            assertEquals("Ricky Montgomery", hit.artist)
            assertEquals("Must NOT block on extra oEmbed round-trip", 0, oembedHits)
            assertEquals("Must NOT block on 2MB totals catalog when fast lookup hits", 0, totalsHits)
            assertEquals(1, ddgHits)

            // Second lookup hits instant L0 RAM cache with ZERO extra network calls
            val cachedHit = client.resolveSpotifyTrack("Mr Lover Man")
            assertEquals("60GNcfTVPbKYpdgyYDqUPq", cachedHit?.trackId)
            assertEquals(1, ddgHits)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `valorant client fetches real-time live scores, enriches active map name, and matches reversed team filters`() = runTest {
        val liveScoreJson = """
            {
              "data": {
                "status": 200,
                "segments": [{
                  "team1": "LOUD",
                  "team2": "ENVY",
                  "score1": "0",
                  "score2": "0",
                  "team1_round_ct": "N/A",
                  "team1_round_t": "6",
                  "team2_round_ct": "2",
                  "team2_round_t": "N/A",
                  "current_map": "Unknown",
                  "time_until_match": "LIVE",
                  "match_event": "Red Bull Home Ground 2026",
                  "match_series": "Main Event: Quarterfinals",
                  "match_id": "799375"
                }]
              }
            }
        """.trimIndent()
        val matchDetailJson = """
            {
              "status": "OK",
              "data": {
                "id": "799375",
                "status": "live",
                "format": "Bo1",
                "event": { "name": "Red Bull Home Ground 2026", "series": "Main Event: Quarterfinals" },
                "teams": [
                  { "name": "LOUD", "score": 0 },
                  { "name": "ENVY", "score": 0 }
                ],
                "maps": [{
                  "name": "Summit",
                  "status": "upcoming",
                  "teams": [
                    { "name": "LOUD", "score": null, "roundsCt": 0, "roundsT": 6 },
                    { "name": "ENVY", "score": null, "roundsCt": 2, "roundsT": 0 }
                  ],
                  "rounds": [{ "number": 8, "score": "6-2", "winner": "ENVY" }]
                }]
              }
            }
        """.trimIndent()

        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.contains("/match?q=live_score") -> MockResponse().setResponseCode(200).setBody(liveScoreJson)
                    p.endsWith("/api/v1/matches/799375") -> MockResponse().setResponseCode(200).setBody(matchDetailJson)
                    else -> MockResponse().setResponseCode(200).setBody("""{"data":{"segments":[]}}""")
                }
            }
        }
        server.start()
        try {
            val client = ValorantEsportsClient(
                endpointUrlProvider = { "" },
                apiKeyProvider = { null },
                publicLiveFallbackUrl = server.url("/match?q=live_score").toString(),
                liveMatchDetailBaseUrl = server.url("/api/v1/matches").toString(),
                publicUpcomingFallbackUrl = server.url("/upcoming").toString(),
                publicResultsFallbackUrl = server.url("/results").toString(),
                gameVersionUrl = "",
                vlrNewsRssUrl = "",
            )

            // Must match reversed matchup filter "ENVY vs LOUD", report LIVE NOW first, exact map Summit, and 6 - 2 score!
            val res = client.fetchMatches(teamFilter = "ENVY vs LOUD", focus = "matches", forceRefresh = true)
            assertTrue("Expected live match success: ${res.exceptionOrNull()}", res.isSuccess)
            val text = res.getOrThrow()
            assertTrue("Expected LIVE NOW header: $text", text.startsWith("LIVE NOW"))
            assertTrue("Expected LOUD 6 - 2 ENVY on Summit: $text", text.contains("LOUD 6 - 2 ENVY on Summit"))
            assertTrue("Expected Red Bull Home Ground 2026: $text", text.contains("Red Bull Home Ground 2026"))
        } finally {
            server.shutdown()
        }
    }
}
