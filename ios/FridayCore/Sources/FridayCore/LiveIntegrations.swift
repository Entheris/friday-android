import Foundation

public struct WeatherSummary: Sendable, Equatable {
    public let locationLabel: String
    public let temperatureC: Double
    public let apparentC: Double
    public let humidityPercent: Int
    public let condition: String
    public let highC: Double?
    public let lowC: Double?

    public func toBriefString() -> String {
        var parts = ["\(locationLabel): \(Int(temperatureC.rounded()))°C (feels like \(Int(apparentC.rounded()))°C), \(condition), humidity \(humidityPercent)%."]
        if let hi = highC, let lo = lowC {
            parts.append("Today's range: \(Int(lo.rounded()))°C – \(Int(hi.rounded()))°C.")
        }
        return parts.joined(separator: " ")
    }
}

public struct SpotifyTrackResolved: Sendable, Equatable {
    public let trackId: String
    public let title: String
    public let artist: String
    public let source: String
}

public actor FridayLiveIntegrations {
    private let session: URLSession
    private var spotifyTrackCache: [String: SpotifyTrackResolved] = [:]
    private var dailyChartsCache: [String: (Date, [(title: String, artist: String, trackId: String, streams: String)])] = [:]
    private var totalsCatalogCache: (Date, [(title: String, artist: String, trackId: String, streams: String)])?

    public init(session: URLSession? = nil) {
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.default
            cfg.timeoutIntervalForRequest = 8
            cfg.timeoutIntervalForResource = 12
            self.session = URLSession(configuration: cfg)
        }
    }

    // MARK: - Live Open-Meteo Weather (Zero API Key)
    public func fetchWeather(city: String) async throws -> WeatherSummary {
        let query = city.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Bacolod City" : city.trimmingCharacters(in: .whitespacesAndNewlines)
        let candidateQueries = [query, query.replacingOccurrences(of: #"(?i)\s+city$"#, with: "", options: .regularExpression)]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        var geo: (name: String, admin1: String, country: String, lat: Double, lon: Double)?
        for q in candidateQueries {
            if let found = try? await geocodeCity(q) {
                geo = found
                break
            }
        }
        guard let place = geo else {
            throw NSError(domain: "FridayWeather", code: 404, userInfo: [NSLocalizedDescriptionKey: "Couldn't find location '\(query)'."])
        }

        let label = [place.name, place.admin1, place.country].filter { !$0.isEmpty }.joined(separator: ", ")
        return try await fetchWeather(latitude: place.lat, longitude: place.lon, locationLabel: label)
    }

    public func fetchWeather(latitude: Double, longitude: Double, locationLabel: String) async throws -> WeatherSummary {
        let urlStr = "https://api.open-meteo.com/v1/forecast?latitude=\(latitude)&longitude=\(longitude)&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code&daily=temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=1"
        guard let url = URL(string: urlStr) else { throw URLError(.badURL) }
        let (data, _) = try await session.data(from: url)
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let current = root["current"] as? [String: Any] else {
            throw NSError(domain: "FridayWeather", code: 500, userInfo: [NSLocalizedDescriptionKey: "Invalid weather payload."])
        }

        let temp = (current["temperature_2m"] as? NSNumber)?.doubleValue ?? 0
        let feels = (current["apparent_temperature"] as? NSNumber)?.doubleValue ?? temp
        let hum = (current["relative_humidity_2m"] as? NSNumber)?.intValue ?? 0
        let code = (current["weather_code"] as? NSNumber)?.intValue ?? 0
        let daily = root["daily"] as? [String: Any]
        let hi = (daily?["temperature_2m_max"] as? [NSNumber])?.first?.doubleValue
        let lo = (daily?["temperature_2m_min"] as? [NSNumber])?.first?.doubleValue
        let cleanLabel = locationLabel.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Current Location" : locationLabel

        return WeatherSummary(
            locationLabel: cleanLabel,
            temperatureC: temp,
            apparentC: feels,
            humidityPercent: hum,
            condition: weatherCodeDescription(code),
            highC: hi,
            lowC: lo
        )
    }

    public func reverseGeocodeCity(latitude: Double, longitude: Double) async -> String? {
        guard let url = URL(string: "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=\(latitude)&longitude=\(longitude)&localityLanguage=en"),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            return nil
        }
        let city = (root["city"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (root["locality"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (root["principalSubdivision"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        guard let city else { return nil }
        let country = root["countryName"] as? String ?? ""
        return [city, country].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    private func geocodeCity(_ query: String) async throws -> (String, String, String, Double, Double)? {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://geocoding-api.open-meteo.com/v1/search?name=\(encoded)&count=1&language=en&format=json") else {
            return nil
        }
        let (data, _) = try await session.data(from: url)
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let results = root["results"] as? [[String: Any]],
              let first = results.first,
              let lat = (first["latitude"] as? NSNumber)?.doubleValue,
              let lon = (first["longitude"] as? NSNumber)?.doubleValue else {
            return nil
        }
        return (
            first["name"] as? String ?? query,
            first["admin1"] as? String ?? "",
            first["country"] as? String ?? "",
            lat,
            lon
        )
    }

    private func weatherCodeDescription(_ code: Int) -> String {
        switch code {
        case 0: return "Clear sky"
        case 1, 2: return "Partly cloudy"
        case 3: return "Overcast"
        case 45, 48: return "Foggy"
        case 51...57: return "Drizzle"
        case 61...67: return "Rain"
        case 71...77: return "Snow"
        case 80...82: return "Rain showers"
        case 95...99: return "Thunderstorm"
        default: return "Cloudy"
        }
    }

    // MARK: - Real-Time Live Valorant Scores, Active Map & Schedule (Zero API Key)
    public func fetchValorantLiveBrief(teamFilter: String = "") async -> String {
        async let liveTask = fetchValorantLiveOngoing(teamFilter: teamFilter)
        async let upcomingTask = fetchVlrSimpleList(urlString: "https://vlrggapi.vercel.app/match?q=upcoming", teamFilter: teamFilter)
        async let resultsTask = fetchVlrSimpleList(urlString: "https://vlrggapi.vercel.app/match?q=results", teamFilter: teamFilter)
        async let versionTask = fetchValorantPatchVersion()

        var sections: [String] = []
        let live = await liveTask
        if !live.isEmpty {
            sections.append("LIVE NOW — Ongoing Valorant Matches (real-time round scores):\n\(live)")
        }
        let upcoming = await upcomingTask
        if !upcoming.isEmpty {
            sections.append("Upcoming Valorant Matches:\n\(upcoming)")
        }
        let results = await resultsTask
        if !results.isEmpty {
            sections.append("Recent Valorant Results:\n\(results)")
        }
        let version = await versionTask
        if !version.isEmpty {
            sections.append(version)
        }
        return sections.isEmpty ? "Could not fetch live Valorant match feeds right now." : sections.joined(separator: "\n\n")
    }

    private func fetchValorantLiveOngoing(teamFilter: String) async -> String {
        var idsAndFallbacks: [(id: String, fallbackLine: String, searchable: String)] = []

        if let url = URL(string: "https://vlrggapi.vercel.app/match?q=live_score"),
           let (data, _) = try? await session.data(from: url),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let dataObj = root["data"] as? [String: Any],
           let segments = dataObj["segments"] as? [[String: Any]] {
            for seg in segments {
                let t1 = seg["team1"] as? String ?? "TBD"
                let t2 = seg["team2"] as? String ?? "TBD"
                let id = seg["match_id"] as? String ?? ""
                let event = seg["match_event"] as? String ?? ""
                let series = seg["match_series"] as? String ?? ""
                let r1 = (Int(seg["team1_round_ct"] as? String ?? "") ?? 0) + (Int(seg["team1_round_t"] as? String ?? "") ?? 0)
                let r2 = (Int(seg["team2_round_ct"] as? String ?? "") ?? 0) + (Int(seg["team2_round_t"] as? String ?? "") ?? 0)
                let fallback = "LIVE: \(t1) \(r1) - \(r2) \(t2) | \(event) — \(series)"
                idsAndFallbacks.append((id, fallback, "\(t1) \(t2) \(event) \(series)"))
            }
        }

        if idsAndFallbacks.isEmpty,
           let url = URL(string: "https://vlr.orlandomm.net/api/v1/matches?status=live"),
           let (data, _) = try? await session.data(from: url),
           let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let items = root["data"] as? [[String: Any]] {
            for item in items where (item["status"] as? String ?? "").lowercased() == "live" {
                let id = item["id"] as? String ?? ""
                let teams = item["teams"] as? [[String: Any]] ?? []
                let t1 = teams.first?["name"] as? String ?? "TBD"
                let t2 = teams.dropFirst().first?["name"] as? String ?? "TBD"
                let s1 = teams.first?["score"] as? String ?? "0"
                let s2 = teams.dropFirst().first?["score"] as? String ?? "0"
                let tourney = item["tournament"] as? String ?? ""
                idsAndFallbacks.append((id, "LIVE: \(t1) \(s1) - \(s2) \(t2) | \(tourney)", "\(t1) \(t2) \(tourney)"))
            }
        }

        let filtered = idsAndFallbacks.filter { Self.matchesTeamFilter(searchable: $0.searchable, filter: teamFilter) }.prefix(4)
        guard !filtered.isEmpty else { return "" }

        var lines: [String] = []
        for entry in filtered {
            if !entry.id.isEmpty, let detail = await fetchValorantMatchDetail(matchId: entry.id) {
                lines.append("- \(detail)")
            } else {
                lines.append("- \(entry.fallbackLine)")
            }
        }
        return lines.joined(separator: "\n")
    }

    private func fetchValorantMatchDetail(matchId: String) async -> String? {
        guard let url = URL(string: "https://vlr.orlandomm.net/api/v1/matches/\(matchId)"),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any] else {
            return nil
        }
        return Self.parseValorantDetailObject(d)
    }

    public static func parseValorantDetailObject(_ data: [String: Any]) -> String? {
        guard let teams = data["teams"] as? [[String: Any]], teams.count >= 2 else { return nil }
        let t1 = teams[0]["name"] as? String ?? "TBD"
        let t2 = teams[1]["name"] as? String ?? "TBD"
        let eventObj = data["event"] as? [String: Any]
        let eventName = eventObj?["name"] as? String ?? ""
        let series = eventObj?["series"] as? String ?? ""
        let format = data["format"] as? String ?? ""
        let maps = data["maps"] as? [[String: Any]] ?? []

        let activeMap = maps.first(where: { m in
            let status = (m["status"] as? String ?? "").lowercased()
            let rounds = m["rounds"] as? [[String: Any]] ?? []
            return !rounds.isEmpty && status != "completed" && status != "finished"
        }) ?? maps.first

        let rawMapName = activeMap?["name"] as? String ?? ""
        let mapName = (rawMapName.isEmpty || rawMapName.lowercased() == "unknown" || rawMapName.lowercased() == "tbd") ? "" : rawMapName

        var r1: Int?
        var r2: Int?
        if let mapTeams = activeMap?["teams"] as? [[String: Any]], mapTeams.count >= 2 {
            let ct1 = (mapTeams[0]["roundsCt"] as? NSNumber)?.intValue ?? 0
            let tt1 = (mapTeams[0]["roundsT"] as? NSNumber)?.intValue ?? 0
            let ct2 = (mapTeams[1]["roundsCt"] as? NSNumber)?.intValue ?? 0
            let tt2 = (mapTeams[1]["roundsT"] as? NSNumber)?.intValue ?? 0
            r1 = (mapTeams[0]["score"] as? NSNumber)?.intValue ?? (ct1 + tt1)
            r2 = (mapTeams[1]["score"] as? NSNumber)?.intValue ?? (ct2 + tt2)
        }

        let scoreStr = (r1 != nil && r2 != nil) ? "\(t1) \(r1!) - \(r2!) \(t2)" : "\(t1) vs \(t2)"
        let mapPart = mapName.isEmpty ? "" : " on \(mapName)"
        let eventPart = [eventName, series, format].filter { !$0.isEmpty }.joined(separator: " — ")
        return ["LIVE: \(scoreStr)\(mapPart)", eventPart].filter { !$0.isEmpty }.joined(separator: " | ")
    }

    private func fetchVlrSimpleList(urlString: String, teamFilter: String) async -> String {
        guard let url = URL(string: urlString),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let dataObj = root["data"] as? [String: Any],
              let segments = dataObj["segments"] as? [[String: Any]] else {
            return ""
        }
        var lines: [String] = []
        for seg in segments {
            let t1 = seg["team1"] as? String ?? "TBD"
            let t2 = seg["team2"] as? String ?? "TBD"
            let event = seg["match_event"] as? String ?? seg["tournament_name"] as? String ?? ""
            let timing = seg["time_until_match"] as? String ?? seg["time_completed"] as? String ?? ""
            let s1 = seg["score1"] as? String
            let s2 = seg["score2"] as? String
            let core = (s1 != nil && s2 != nil) ? "\(t1) \(s1!) - \(s2!) \(t2)" : "\(t1) vs \(t2)"
            let line = [core, event, timing].filter { !$0.isEmpty }.joined(separator: " | ")
            if Self.matchesTeamFilter(searchable: line, filter: teamFilter) {
                lines.append("- \(line)")
                if lines.count >= 5 { break }
            }
        }
        return lines.joined(separator: "\n")
    }

    private func fetchValorantPatchVersion() async -> String {
        guard let url = URL(string: "https://valorant-api.com/v1/version"),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let d = root["data"] as? [String: Any],
              let ver = d["version"] as? String, !ver.isEmpty else {
            return ""
        }
        let branch = d["branch"] as? String ?? ""
        let buildDate = String((d["buildDate"] as? String ?? "").prefix(10))
        return "Valorant Live Patch/Client: v\(ver) (\(branch), built \(buildDate))"
    }

    public static func matchesTeamFilter(searchable: String, filter: String) -> Bool {
        let f = filter.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !f.isEmpty else { return true }
        let lower = searchable.lowercased()
        if lower.contains(f) { return true }
        let tokens = f.replacingOccurrences(of: " vs. ", with: ",")
            .replacingOccurrences(of: " vs ", with: ",")
            .replacingOccurrences(of: " v ", with: ",")
            .components(separatedBy: CharacterSet(charactersIn: ",/"))
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { $0.count >= 2 }
        return tokens.contains(where: { lower.contains($0) })
    }

    // MARK: - Live Spotify Charts & Fast Exact 22-Char Track Resolver
    public func warmSpotifyCharts() async {
        async let ph = loadKworbDaily(code: "ph")
        async let gl = loadKworbDaily(code: "global")
        _ = await (ph, gl)
    }

    /// Exports live pre-warmed song titles & artists so iOS `SFSpeechRecognitionRequest.contextualStrings`
    /// recognizes OPM / Filipino & global song titles accurately (e.g. "Isa Lang", "Arthur Nery", "Multo").
    public func cachedMusicVocabulary(limit: Int = 140) async -> [String] {
        var terms: [String] = []
        var seen: Set<String> = []
        let rows = (dailyChartsCache["ph"]?.1 ?? []) + (dailyChartsCache["global"]?.1 ?? [])
        for r in rows {
            for candidate in [r.title, r.artist] {
                let clean = candidate.components(separatedBy: "(").first?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                if clean.count >= 2 && clean.count <= 40 && seen.insert(clean.lowercased()).inserted {
                    terms.append(clean)
                    if terms.count >= limit { return terms }
                }
            }
        }
        return terms
    }

    public func fetchMusicCharts(country: String = "ph", limit: Int = 10) async -> String {
        let code = country.lowercased().contains("global") || country.lowercased().contains("world") ? "global" : "ph"
        let rows = await loadKworbDaily(code: code)
        guard !rows.isEmpty else {
            return "Couldn't load live Spotify charts right now."
        }
        let header = "Spotify Daily Top Songs (\(code == "ph" ? "Philippines" : "Global")):"
        let body = rows.prefix(max(1, min(limit, 20))).enumerated().map { idx, item in
            let streams = item.streams.isEmpty ? "" : " — \(item.streams) daily streams"
            return "\(idx + 1). \(item.title) by \(item.artist)\(streams)"
        }.joined(separator: "\n")
        return "\(header)\n\(body)"
    }

    public func resolveSpotifyTrack(query: String) async -> SpotifyTrackResolved? {
        let cleaned = query.trimmingCharacters(in: CharacterSet(charactersIn: ".?! "))
        guard !cleaned.isEmpty else { return nil }
        let normKey = Self.normalizeTrackText(cleaned)
        if let hit = spotifyTrackCache[normKey] { return hit }

        // L1: Pre-warmed PH + Global Daily Top 400 (<2ms when warm)
        async let phRows = loadKworbDaily(code: "ph")
        async let glRows = loadKworbDaily(code: "global")
        let combined = await phRows + glRows
        if let match = Self.bestChartMatch(query: cleaned, rows: combined, minScore: 85) {
            spotifyTrackCache[normKey] = match
            return match
        }

        // L2: Fast DuckDuckGo Lite with Safari UA + percent-unescaping
        if let encoded = "site:open.spotify.com/track \(cleaned)".addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
           let url = URL(string: "https://lite.duckduckgo.com/lite/?q=\(encoded)") {
            var req = URLRequest(url: url)
            req.timeoutInterval = 3.5
            req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1", forHTTPHeaderField: "User-Agent")
            if let (data, _) = try? await session.data(for: req),
               let rawHtml = String(data: data, encoding: .utf8) {
                let decodedHtml = rawHtml.removingPercentEncoding ?? rawHtml
                if let trackId = Self.firstRegexCapture(in: decodedHtml, pattern: #"open\.spotify\.com(?:/intl-[a-z]{2})?/track/([A-Za-z0-9]{22})"#) {
                    let hit = SpotifyTrackResolved(trackId: trackId, title: cleaned, artist: "", source: "spotify-fast")
                    spotifyTrackCache[normKey] = hit
                    return hit
                }
            }
        }

        // L3: Kworb PH + Global historical totals catalog (25,000+ songs — covers Mr. Loverman, classics, OPM, indie!)
        let totals = await loadKworbTotalsCatalog()
        if let hit = Self.bestChartMatch(query: cleaned, rows: totals, minScore: 70) {
            spotifyTrackCache[normKey] = hit
            return hit
        }

        // Relaxed L1 fallback if score >= 65
        if let relaxed = Self.bestChartMatch(query: cleaned, rows: combined, minScore: 65) {
            spotifyTrackCache[normKey] = relaxed
            return relaxed
        }
        return nil
    }

    public func resolveAppleMusicTrack(query: String) async -> (title: String, artist: String, url: URL)? {
        guard let encoded = query.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://itunes.apple.com/search?term=\(encoded)&media=music&entity=song&limit=1"),
              let (data, _) = try? await session.data(from: url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let results = root["results"] as? [[String: Any]],
              let first = results.first,
              let viewStr = first["trackViewUrl"] as? String,
              let trackURL = URL(string: viewStr) else {
            return nil
        }
        let title = first["trackName"] as? String ?? query
        let artist = first["artistName"] as? String ?? ""
        return (title, artist, trackURL)
    }

    private func loadKworbTotalsCatalog() async -> [(title: String, artist: String, trackId: String, streams: String)] {
        if let cached = totalsCatalogCache, Date().timeIntervalSince(cached.0) < 21_600 {
            return cached.1
        }
        async let phCat = fetchKworbTotals(code: "ph")
        async let glCat = fetchKworbTotals(code: "global")
        let merged = await phCat + glCat
        if !merged.isEmpty {
            totalsCatalogCache = (Date(), merged)
        }
        return merged
    }

    private func fetchKworbTotals(code: String) async -> [(title: String, artist: String, trackId: String, streams: String)] {
        guard let url = URL(string: "https://kworb.net/spotify/country/\(code)_daily_totals.html") else { return [] }
        var req = URLRequest(url: url)
        req.timeoutInterval = 6
        req.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X)", forHTTPHeaderField: "User-Agent")
        guard let (data, _) = try? await session.data(for: req),
              let html = String(data: data, encoding: .utf8) else {
            return []
        }
        return Self.parseKworbTotalsHtml(html)
    }

    public static func parseKworbTotalsHtml(_ html: String) -> [(title: String, artist: String, trackId: String, streams: String)] {
        guard let divRegex = try? NSRegularExpression(pattern: #"(?is)<div>(.*?)</div>"#),
              let trackRegex = try? NSRegularExpression(pattern: #"(?is)href=["'][^"']*track/([A-Za-z0-9]{22})\.html["'][^>]*>(.*?)</a>"#),
              let artistRegex = try? NSRegularExpression(pattern: #"(?is)href=["'][^"']*artist/[^"']*["'][^>]*>(.*?)</a>"#) else {
            return []
        }
        var out: [(String, String, String, String)] = []
        let nsHtml = html as NSString
        for m in divRegex.matches(in: html, range: NSRange(location: 0, length: nsHtml.length)) {
            let cell = nsHtml.substring(with: m.range(at: 1))
            let nsCell = cell as NSString
            guard let tm = trackRegex.firstMatch(in: cell, range: NSRange(location: 0, length: nsCell.length)) else { continue }
            let trackId = nsCell.substring(with: tm.range(at: 1))
            let title = stripHtml(nsCell.substring(with: tm.range(at: 2)))
            guard !title.isEmpty else { continue }
            let artist = artistRegex.firstMatch(in: cell, range: NSRange(location: 0, length: nsCell.length))
                .map { stripHtml(nsCell.substring(with: $0.range(at: 1))) } ?? ""
            out.append((title, artist, trackId, ""))
        }
        return out
    }

    private func loadKworbDaily(code: String) async -> [(title: String, artist: String, trackId: String, streams: String)] {
        if let cached = dailyChartsCache[code], Date().timeIntervalSince(cached.0) < 1200 {
            return cached.1
        }
        guard let url = URL(string: "https://kworb.net/spotify/country/\(code)_daily.html"),
              let (data, _) = try? await session.data(from: url),
              let html = String(data: data, encoding: .utf8) else {
            return []
        }
        let rows = Self.parseKworbDailyHtml(html)
        if !rows.isEmpty {
            dailyChartsCache[code] = (Date(), rows)
        }
        return rows
    }

    public static func parseKworbDailyHtml(_ html: String) -> [(title: String, artist: String, trackId: String, streams: String)] {
        guard let trRegex = try? NSRegularExpression(pattern: #"(?is)<tr[^>]*>(.*?)</tr>"#),
              let tdRegex = try? NSRegularExpression(pattern: #"(?is)<td[^>]*>(.*?)</td>"#),
              let trackRegex = try? NSRegularExpression(pattern: #"(?is)href=["'][^"']*track/([A-Za-z0-9]{22})\.html["'][^>]*>(.*?)</a>"#),
              let artistRegex = try? NSRegularExpression(pattern: #"(?is)href=["'][^"']*artist/[^"']*["'][^>]*>(.*?)</a>"#) else {
            return []
        }
        var out: [(String, String, String, String)] = []
        let nsHtml = html as NSString
        for m in trRegex.matches(in: html, range: NSRange(location: 0, length: nsHtml.length)) {
            let row = nsHtml.substring(with: m.range(at: 1))
            let nsRow = row as NSString
            let tds = tdRegex.matches(in: row, range: NSRange(location: 0, length: nsRow.length)).map { nsRow.substring(with: $0.range(at: 1)) }
            guard tds.count >= 7 else { continue }
            let cell = tds[2]
            let nsCell = cell as NSString
            guard let tm = trackRegex.firstMatch(in: cell, range: NSRange(location: 0, length: nsCell.length)) else { continue }
            let trackId = nsCell.substring(with: tm.range(at: 1))
            let title = stripHtml(nsCell.substring(with: tm.range(at: 2)))
            let artists = artistRegex.matches(in: cell, range: NSRange(location: 0, length: nsCell.length))
                .map { stripHtml(nsCell.substring(with: $0.range(at: 1))) }
                .filter { !$0.isEmpty }
            let streams = stripHtml(tds[6])
            if !title.isEmpty {
                out.append((title, artists.joined(separator: ", "), trackId, streams))
            }
            if out.count >= 200 { break }
        }
        return out
    }

    public static func bestChartMatch(
        query: String,
        rows: [(title: String, artist: String, trackId: String, streams: String)],
        minScore: Int = 85
    ) -> SpotifyTrackResolved? {
        let qNorm = normalizeTrackText(query)
        let qCollapsed = qNorm.replacingOccurrences(of: " ", with: "")
        guard !qNorm.isEmpty else { return nil }

        let byParts = qNorm.components(separatedBy: " by ")
        let hasExplicitBy = byParts.count == 2 && !byParts[0].isEmpty && !byParts[1].isEmpty
        let qTitle = hasExplicitBy ? byParts[0] : qNorm
        let qTitleCollapsed = qTitle.replacingOccurrences(of: " ", with: "")
        let qArtist = hasExplicitBy ? byParts[1] : ""
        let fullTokens = qNorm.split(separator: " ").map(String.init).filter { $0.count >= 2 }

        var best: (SpotifyTrackResolved, Int)?
        for r in rows {
            let tNorm = normalizeTrackText(r.title)
            let tBase = normalizeTrackText(r.title.components(separatedBy: "(").first?.components(separatedBy: " - ").first ?? r.title)
            let tCollapsed = tNorm.replacingOccurrences(of: " ", with: "")
            let tBaseCollapsed = tBase.replacingOccurrences(of: " ", with: "")
            let aNorm = normalizeTrackText(r.artist)
            var score = 0

            if tNorm == qTitle || tBase == qTitle || tCollapsed == qTitleCollapsed || tBaseCollapsed == qTitleCollapsed {
                score += 115
            } else if tNorm.hasPrefix(qTitle + " ") || tBase.hasPrefix(qTitle + " ") {
                score += 88
            } else if tCollapsed.contains(qTitleCollapsed) && qTitleCollapsed.count >= 5 {
                score += 78
            }

            if hasExplicitBy {
                if aNorm == qArtist || aNorm.contains(qArtist) || qArtist.contains(aNorm) {
                    score += 100
                } else {
                    score -= 130 // Hard reject wrong artist when user explicitly specified "by <Artist>"
                }
            } else if score == 0 {
                let combined = "\(tNorm) \(aNorm)"
                if aNorm == qNorm {
                    score += 95
                } else if fullTokens.count >= 2 && fullTokens.allSatisfy({ combined.contains($0) }) {
                    score += 110
                } else if combined.replacingOccurrences(of: " ", with: "").contains(qCollapsed) && qCollapsed.count >= 5 {
                    score += 75
                }
            }

            if score >= minScore && score > (best?.1 ?? 0) {
                best = (SpotifyTrackResolved(trackId: r.trackId, title: r.title, artist: r.artist, source: "spotify-catalog"), score)
            }
        }
        return best?.0
    }

    // MARK: - Gaming Free Drops & Live Web/PH News (Zero API Key)
    public func fetchGamingDealsAndFreeDrops() async -> String {
        guard let url = URL(string: "https://www.gamerpower.com/api/giveaways?type=game&sort-by=popularity"),
              let (data, _) = try? await session.data(from: url),
              let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return "Couldn't load live free PC game giveaways right now."
        }
        let lines = arr.prefix(6).compactMap { item -> String? in
            guard let title = item["title"] as? String else { return nil }
            let worth = item["worth"] as? String ?? "Free"
            let platforms = item["platforms"] as? String ?? "PC"
            return "- \(title) (Normally \(worth) · \(platforms))"
        }
        return lines.isEmpty ? "No active free game giveaways right now." : "Active Free Game Giveaways (GamerPower):\n" + lines.joined(separator: "\n")
    }

    public func fetchNews(query: String) async -> String {
        let clean = query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Philippines Bacolod news" : query
        guard let encoded = clean.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
              let url = URL(string: "https://news.google.com/rss/search?q=\(encoded)&hl=en-PH&gl=PH&ceid=PH:en"),
              let (data, _) = try? await session.data(from: url),
              let xml = String(data: data, encoding: .utf8) else {
            return "Couldn't fetch live news right now."
        }
        guard let itemRegex = try? NSRegularExpression(pattern: #"(?is)<item>(.*?)</item>"#),
              let titleRegex = try? NSRegularExpression(pattern: #"(?is)<title>(.*?)</title>"#),
              let pubRegex = try? NSRegularExpression(pattern: #"(?is)<pubDate>(.*?)</pubDate>"#) else {
            return "No headlines parsed."
        }
        let nsXml = xml as NSString
        var lines: [String] = []
        for m in itemRegex.matches(in: xml, range: NSRange(location: 0, length: nsXml.length)).prefix(6) {
            let item = nsXml.substring(with: m.range(at: 1))
            let nsItem = item as NSString
            guard let tm = titleRegex.firstMatch(in: item, range: NSRange(location: 0, length: nsItem.length)) else { continue }
            let title = Self.stripHtml(nsItem.substring(with: tm.range(at: 1)))
            var pub = ""
            if let pm = pubRegex.firstMatch(in: item, range: NSRange(location: 0, length: nsItem.length)) {
                pub = " · \(Self.stripHtml(nsItem.substring(with: pm.range(at: 1))).prefix(16))"
            }
            if !title.isEmpty { lines.append("- \(title)\(pub)") }
        }
        return lines.isEmpty ? "No live headlines found for '\(clean)'." : "Latest Verified Headlines for \"\(clean)\":\n" + lines.joined(separator: "\n")
    }

    public static func stripHtml(_ raw: String) -> String {
        raw.replacingOccurrences(of: #"<![CDATA["#, with: "")
            .replacingOccurrences(of: #"]]>"#, with: "")
            .replacingOccurrences(of: #"<[^>]+>"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: "&amp;", with: "&")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    public static func normalizeTrackText(_ raw: String) -> String {
        raw.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .replacingOccurrences(of: #"[^a-z0-9\s]+"#, with: " ", options: .regularExpression)
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func firstRegexCapture(in text: String, pattern: String) -> String? {
        guard let r = try? NSRegularExpression(pattern: pattern),
              let m = r.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              m.numberOfRanges > 1,
              let range = Range(m.range(at: 1), in: text) else {
            return nil
        }
        return String(text[range])
    }
}
