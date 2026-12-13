import XCTest
@testable import FridayCore

final class FridayCoreTests: XCTestCase {

    func testSafeMathEvaluator() throws {
        XCTAssertEqual(try SafeMathEvaluator.evaluate("(5 + 2) * 5"), 35.0, accuracy: 0.0001)
        XCTAssertEqual(try SafeMathEvaluator.evaluate("125 * 8 + 42"), 1042.0, accuracy: 0.0001)
        XCTAssertThrowsError(try SafeMathEvaluator.evaluate("10 / (5 - 5)"))
    }

    func testLocalIntentParserHandlesNaturalMusicWeatherAndNotes() {
        let parser = LocalIntentParser()

        let song = parser.parse("Can you play me the song Mr lover man")
        XCTAssertEqual(song?.toolName, FridayToolName.playMusic)
        XCTAssertEqual(song?.arguments["query"], "Mr lover man")

        let spotify = parser.parse("Hey FRIDAY, play Multo on Spotify please.")
        XCTAssertEqual(spotify?.toolName, FridayToolName.playMusic)
        XCTAssertEqual(spotify?.arguments["query"], "Multo")
        XCTAssertEqual(spotify?.arguments["app"], "Spotify")

        let weather = parser.parse("What is the weather in Bacolod right now?")
        XCTAssertEqual(weather?.toolName, FridayToolName.getWeather)
        XCTAssertEqual(weather?.arguments["city"], "Bacolod")

        let note = parser.parse("add a note, meeting on Monday.")
        XCTAssertEqual(note?.toolName, FridayToolName.addNote)
        XCTAssertEqual(note?.arguments["title"], "meeting on Monday")

        XCTAssertNil(parser.parse("play Valorant"))
        XCTAssertNil(parser.parse("Explain quantum entanglement"))
    }

    func testWakeWordMatcherStripsRepeatedWakeAndExtractsOneBreath() {
        let r1 = WakeWordMatcher.extractWakeCommand(from: "Hey Friday hey Friday")
        XCTAssertTrue(r1.matched)
        XCTAssertTrue(r1.command.isEmpty)

        let r2 = WakeWordMatcher.extractWakeCommand(from: "Hey Friday, play Multo on Spotify")
        XCTAssertTrue(r2.matched)
        XCTAssertEqual(r2.command, "play Multo on Spotify")

        let r3 = WakeWordMatcher.extractWakeCommand(from: "Hey friendly")
        XCTAssertTrue(r3.matched)
        XCTAssertTrue(r3.command.isEmpty)

        let r4 = WakeWordMatcher.extractWakeCommand(from: "He is very friendly today")
        XCTAssertFalse(r4.matched)
    }

    func testRelativeDateResolverResolvesWeekday() {
        var comps = DateComponents()
        comps.year = 2026
        comps.month = 12
        comps.day = 13 // Sunday
        let cal = Calendar(identifier: .gregorian)
        let sunday = cal.date(from: comps)!
        let monday = RelativeDateResolver.resolve(from: "meeting on Monday", referenceDate: sunday, calendar: cal)
        XCTAssertEqual(monday?.isoDate, "2026-12-14")
    }

    func testValorantLiveDetailParserExtractsActiveMapAndRounds() {
        let sample: [String: Any] = [
            "format": "Bo1",
            "event": ["name": "Red Bull Home Ground 2026", "series": "Main Event: Quarterfinals"],
            "teams": [["name": "LOUD", "score": 0], ["name": "ENVY", "score": 0]],
            "maps": [[
                "name": "Summit",
                "status": "upcoming",
                "teams": [
                    ["name": "LOUD", "roundsCt": 0, "roundsT": 6],
                    ["name": "ENVY", "roundsCt": 2, "roundsT": 0],
                ],
                "rounds": [["number": 8, "score": "6-2"]],
            ]],
        ]
        let parsed = FridayLiveIntegrations.parseValorantDetailObject(sample)
        XCTAssertNotNil(parsed)
        XCTAssertTrue(parsed?.contains("LOUD 6 - 2 ENVY on Summit") == true)
        XCTAssertTrue(FridayLiveIntegrations.matchesTeamFilter(searchable: "LOUD 6 - 2 ENVY on Summit", filter: "ENVY vs LOUD"))
    }

    func testKworbHtmlParserAndElevenLabsSanitizer() {
        let html = """
        <table id="spotifydaily"><tbody>
        <tr><td>1</td><td>=</td><td><div><a href="../artist/1.html">Cup of Joe</a> - <a href="../track/5tlb0AxuzsMWL2GtEppXGX.html">Multo</a></div></td><td>10</td><td>1</td><td>(x1)</td><td>520,000</td></tr>
        </tbody></table>
        """
        let rows = FridayLiveIntegrations.parseKworbDailyHtml(html)
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows[0].title, "Multo")
        XCTAssertEqual(rows[0].artist, "Cup of Joe")
        XCTAssertEqual(rows[0].trackId, "5tlb0AxuzsMWL2GtEppXGX")

        let clean = ElevenLabsClient.sanitizeForSpeech("**Hello** `world` https://example.com")
        XCTAssertEqual(clean, "Hello world")
    }

    func testIosAppLauncherShortcutsAndValorantLocalFastPath() {
        let parser = LocalIntentParser()

        let openSpotify = parser.parse("Can you open Spotify please?")
        XCTAssertEqual(openSpotify?.toolName, FridayToolName.openApp)
        XCTAssertEqual(openSpotify?.arguments["app_name"], "Spotify")

        let shortcut = parser.parse("Run shortcut Morning Routine")
        XCTAssertEqual(shortcut?.toolName, FridayToolName.runShortcut)
        XCTAssertEqual(shortcut?.arguments["name"], "Morning Routine")

        let val = parser.parse("Valorant live scores")
        XCTAssertEqual(val?.toolName, FridayToolName.valorantEsports)

        let spotifyTarget = FridayBrain.resolveIosAppURL(appName: "Spotify")
        XCTAssertEqual(spotifyTarget?.appURL.absoluteString, "spotify://")

        let discordTarget = FridayBrain.resolveIosAppURL(appName: "Discord")
        XCTAssertEqual(discordTarget?.appURL.absoluteString, "discord://")
    }

    func testGreetingUsesDetectedLocationCityAndBackwardCompatibleSettings() async throws {
        // Legacy JSON without useDeviceLocationForWeather must decode cleanly with default true
        let legacyJson = #"{"userNickname":"boss","defaultCity":"Bacolod City"}"#.data(using: .utf8)!
        let decoded = try JSONDecoder().decode(FridaySettings.self, from: legacyJson)
        XCTAssertTrue(decoded.useDeviceLocationForWeather)
        XCTAssertEqual(decoded.defaultCity, "Bacolod City")

        let brain = FridayBrain()
        let detectedWeather = WeatherSummary(
            locationLabel: "Makati, Metro Manila, Philippines",
            temperatureC: 30.2,
            apparentC: 34.0,
            humidityPercent: 72,
            condition: "Partly cloudy",
            highC: 32.0,
            lowC: 25.0
        )
        let greeting = await brain.buildGreeting(settings: decoded, weather: detectedWeather, openNotesCount: 0)
        XCTAssertTrue(greeting.contains("Makati is 30° and partly cloudy."))
    }

    func testSpotifyPkceAndFuzzyTotalsTrackMatching() {
        // RFC 7636 PKCE S256 test vector
        let verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        XCTAssertEqual(SpotifyConnectClient.codeChallenge(for: verifier), "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM")

        let authUrl = SpotifyConnectClient.buildAuthorizeURL(clientId: "test_client_id", codeVerifier: verifier)
        XCTAssertTrue(authUrl?.absoluteString.contains("code_challenge_method=S256") == true)
        XCTAssertTrue(authUrl?.absoluteString.contains("user-modify-playback-state") == true)

        let totalsHtml = """
        <tr><td class="text"><div><a href="../artist/1.html">Ricky Montgomery</a> - <a href="../track/2IVsRhKrx8hlQBOWy4qebo.html">Mr Loverman</a></div></td></tr>
        <tr><td class="text"><div><a href="../artist/2.html">Cup of Joe</a> - <a href="../track/5tlb0AxuzsMWL2GtEppXGX.html">Multo</a></div></td></tr>
        """
        let catalog = FridayLiveIntegrations.parseKworbTotalsHtml(totalsHtml)
        XCTAssertEqual(catalog.count, 2)

        // Collapsed-space fuzzy match: "Mr lover man" must resolve to "Mr Loverman" (exact 22-char track ID)
        let match = FridayLiveIntegrations.bestChartMatch(query: "Mr lover man", rows: catalog, minScore: 70)
        XCTAssertEqual(match?.trackId, "2IVsRhKrx8hlQBOWy4qebo")
        XCTAssertEqual(match?.artist, "Ricky Montgomery")
    }

    func testSpotifyStrictCandidateScoringFixesIsaLangByArthurNery() {
        let parser = LocalIntentParser()
        let parsed = parser.parse("Play Isa Lang by Arthur Nery")
        XCTAssertEqual(parsed?.toolName, FridayToolName.playMusic)
        XCTAssertEqual(parsed?.arguments["query"], "Isa Lang by Arthur Nery")

        let split = SpotifyConnectClient.splitTitleAndArtist("Isa Lang by Arthur Nery on Spotify")
        XCTAssertEqual(split.title, "Isa Lang")
        XCTAssertEqual(split.artist, "Arthur Nery")

        // Must pick exact original "Isa lang" by Arthur Nery over higher-popularity unrelated "Alam Ko Na" by DENY and Karaoke cover
        let candidates: [SpotifyConnectClient.SpotifySearchCandidate] = [
            .init(trackId: "5sxzyd1SIx7COY68mfEO3y", title: "Alam Ko Na", artist: "DENȲ", popularity: 95),
            .init(trackId: "karaoke123456789012345", title: "Isa Lang (Karaoke Version)", artist: "Arthur Nery Tribute", popularity: 75),
            .init(trackId: "0HAG6nIiEKd75yGpovuSJQ", title: "Isa lang", artist: "Arthur Nery", popularity: 82),
        ]
        let winner = SpotifyConnectClient.pickBestCandidate(query: "Isa Lang by Arthur Nery", candidates: candidates)
        XCTAssertEqual(winner?.trackId, "0HAG6nIiEKd75yGpovuSJQ")
        XCTAssertEqual(winner?.artist, "Arthur Nery")

        // When only unrelated song is returned, must return nil (hard-reject wrong track!)
        let wrongOnly: [SpotifyConnectClient.SpotifySearchCandidate] = [
            .init(trackId: "5sxzyd1SIx7COY68mfEO3y", title: "Alam Ko Na", artist: "DENȲ", popularity: 95),
        ]
        XCTAssertNil(SpotifyConnectClient.pickBestCandidate(query: "Isa Lang by Arthur Nery", candidates: wrongOnly))

        // Regression test: query WITHOUT "by" ("Isa Lang Arthur Nery") must match all combined tokens (+110), not be rejected by partial title score
        let noByWinner = SpotifyConnectClient.pickBestCandidate(query: "Isa Lang Arthur Nery", candidates: candidates)
        XCTAssertEqual(noByWinner?.trackId, "0HAG6nIiEKd75yGpovuSJQ")

        // Regression test: app-prefixed prompt ("Spotify play Isa Lang by Arthur Nery")
        let appPrefixed = parser.parse("Spotify play Isa Lang by Arthur Nery")
        XCTAssertEqual(appPrefixed?.toolName, FridayToolName.playMusic)
        XCTAssertEqual(appPrefixed?.arguments["query"], "Isa Lang by Arthur Nery")
        XCTAssertEqual(appPrefixed?.arguments["app"], "Spotify")
    }

    func testGeminiModelRankingLegacyMigrationAndErrorExtraction() throws {
        // Legacy saved "gemini-2.5-flash" must auto-migrate on decode to "gemini-flash-latest"
        let legacyJson = #"{"userNickname":"boss","geminiModel":"gemini-2.5-flash"}"#.data(using: .utf8)!
        let decoded = try JSONDecoder().decode(FridaySettings.self, from: legacyJson)
        XCTAssertEqual(decoded.geminiModel, FridaySettings.defaultGeminiModel)

        // Filter & rank live /v1beta/models output: drop embedding/imagen/veo/tts/gemma, prioritize Flash 3.x / latest
        let ranked = FridayBrain.filterAndRankChatModels([
            "models/text-embedding-004",
            "models/imagen-3.0-generate-002",
            "models/gemma-3-27b-it",
            "models/gemini-2.5-pro",
            "models/gemini-3.5-flash-lite",
            "models/gemini-flash-latest",
        ])
        XCTAssertEqual(ranked.first, "gemini-flash-latest")
        XCTAssertTrue(ranked.contains("gemini-3.5-flash-lite"))
        XCTAssertFalse(ranked.contains("text-embedding-004"))
        XCTAssertFalse(ranked.contains("imagen-3.0-generate-002"))
        XCTAssertFalse(ranked.contains("gemma-3-27b-it"))

        let chain = FridayBrain.buildGeminiFallbackChain(excluding: "gemini-2.5-flash", liveModels: ranked)
        XCTAssertFalse(chain.contains("gemini-2.5-flash"))
        XCTAssertEqual(chain.first, "gemini-flash-latest")

        // Clean error extraction (never dump raw JSON!)
        let errJson = #"{"error":{"code":404,"message":"This model models/gemini-2.5-flash is no longer available to new users."}}"#.data(using: .utf8)!
        XCTAssertEqual(
            FridayBrain.extractGeminiErrorMessage(from: errJson),
            "This model models/gemini-2.5-flash is no longer available to new users."
        )
    }

    func testGeminiAutoFailoverOn404AndAutoPersist() async {
        final class MockDelegate: FridayLocalToolDelegate, @unchecked Sendable {
            private let lock = NSLock()
            var autoSelectedModel: String?
            func saveMemory(key: String, value: String) async -> String { "" }
            func searchMemory(query: String) async -> String { "" }
            func addNote(title: String) async -> String { "" }
            func listNotes() async -> String { "" }
            func deviceStatusSummary() async -> String { "" }
            func didAutoSelectGeminiModel(_ model: String) async {
                lock.lock()
                autoSelectedModel = model
                lock.unlock()
            }
        }

        final class MockGeminiURLProtocol: URLProtocol {
            static let lock = NSLock()
            nonisolated(unsafe) static var handler: ((URLRequest) throws -> (HTTPURLResponse, Data))?
            override class func canInit(with request: URLRequest) -> Bool { true }
            override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
            override func startLoading() {
                Self.lock.lock()
                let fn = Self.handler
                Self.lock.unlock()
                guard let fn else {
                    client?.urlProtocol(self, didFailWithError: URLError(.badURL))
                    return
                }
                do {
                    let (resp, data) = try fn(request)
                    client?.urlProtocol(self, didReceive: resp, cacheStoragePolicy: .notAllowed)
                    client?.urlProtocol(self, didLoad: data)
                    client?.urlProtocolDidFinishLoading(self)
                } catch {
                    client?.urlProtocol(self, didFailWithError: error)
                }
            }
            override func stopLoading() {}
        }

        let cfg = URLSessionConfiguration.ephemeral
        cfg.protocolClasses = [MockGeminiURLProtocol.self]
        let mockSession = URLSession(configuration: cfg)
        let brain = FridayBrain(session: mockSession)
        let delegate = MockDelegate()

        MockGeminiURLProtocol.lock.lock()
        MockGeminiURLProtocol.handler = { req in
            let urlStr = req.url?.absoluteString ?? ""
            if urlStr.contains("/v1beta/models/gemini-2.5-flash:generateContent") {
                let body = #"{"error":{"code":404,"message":"This model models/gemini-2.5-flash is no longer available to new users."}}"#.data(using: .utf8)!
                return (HTTPURLResponse(url: req.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!, body)
            }
            if urlStr.contains("/v1beta/models?pageSize=100") {
                let body = #"{"models":[{"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},{"name":"models/gemini-3.5-flash-lite","supportedGenerationMethods":["generateContent"]}]}"#.data(using: .utf8)!
                return (HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!, body)
            }
            if urlStr.contains("/v1beta/models/gemini-3.5-flash-lite:generateContent") {
                let body = #"{"candidates":[{"content":{"role":"model","parts":[{"text":"Take a quick shower first, boss — you'll feel way sharper for your game right after."}]}}]}"#.data(using: .utf8)!
                return (HTTPURLResponse(url: req.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!, body)
            }
            let body = #"{"error":{"code":404,"message":"Not found"}}"#.data(using: .utf8)!
            return (HTTPURLResponse(url: req.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!, body)
        }
        MockGeminiURLProtocol.lock.unlock()

        var settings = FridaySettings()
        settings.geminiModel = "gemini-2.5-flash" // Simulate user still having retired model saved!

        let resp = await brain.handleTurn(
            prompt: "What should I do right now, take a bath or play?",
            sessionId: "test-s1",
            history: [],
            memoryFacts: [],
            notes: [],
            settings: settings,
            geminiApiKey: "dummy-unit-test-key",
            openAiApiKey: nil,
            localDelegate: delegate,
            onStatus: { _ in }
        )

        XCTAssertFalse(resp.message.isError)
        XCTAssertTrue(resp.message.content.contains("Take a quick shower first"))
        XCTAssertEqual(resp.message.modelUsed, "gemini/gemini-3.5-flash-lite")
        XCTAssertEqual(delegate.autoSelectedModel, "gemini-3.5-flash-lite")
    }
}
