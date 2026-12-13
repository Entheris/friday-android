import CryptoKit
import Foundation

public struct SpotifyTokens: Codable, Sendable, Equatable {
    public let accessToken: String
    public let refreshToken: String
    public let expiresAtMs: Int64

    public init(accessToken: String, refreshToken: String, expiresAtMs: Int64) {
        self.accessToken = accessToken
        self.refreshToken = refreshToken
        self.expiresAtMs = expiresAtMs
    }

    public var isExpiredOrExpiringSoon: Bool {
        Int64(Date().timeIntervalSince1970 * 1000) >= (expiresAtMs - 60_000)
    }
}

public enum SpotifyAutoplayOutcome: Sendable, Equatable {
    case playingNow(track: SpotifyTrackResolved, deviceName: String?)
    case needsDeviceWake(track: SpotifyTrackResolved)
    case premiumRequired(track: SpotifyTrackResolved)
    case trackNotFound
    case authExpired
    case failed(String)
}

/// Official Spotify Web API PKCE client (no Client Secret required):
/// - Searches Spotify's full 100M+ catalog via `/v1/search`
/// - Triggers REAL hands-free automatic playback on iPhone / Spotify Connect via `PUT /v1/me/player/play`
public struct SpotifyConnectClient: Sendable {
    public static let iosRedirectUri = "friday://spotify-callback"
    public static let scopes = "user-modify-playback-state user-read-playback-state"

    public init() {}

    public static func generateCodeVerifier() -> String {
        var bytes = [UInt8](repeating: 0, count: 48)
        for i in 0..<bytes.count {
            bytes[i] = UInt8.random(in: 0...255)
        }
        return base64UrlEncode(Data(bytes))
    }

    public static func codeChallenge(for verifier: String) -> String {
        let hash = SHA256.hash(data: Data(verifier.utf8))
        return base64UrlEncode(Data(hash))
    }

    public static func buildAuthorizeURL(
        clientId: String,
        codeVerifier: String,
        redirectUri: String = iosRedirectUri
    ) -> URL? {
        var comps = URLComponents(string: "https://accounts.spotify.com/authorize")
        comps?.queryItems = [
            URLQueryItem(name: "client_id", value: clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            URLQueryItem(name: "response_type", value: "code"),
            URLQueryItem(name: "redirect_uri", value: redirectUri),
            URLQueryItem(name: "scope", value: scopes),
            URLQueryItem(name: "code_challenge_method", value: "S256"),
            URLQueryItem(name: "code_challenge", value: codeChallenge(for: codeVerifier)),
        ]
        return comps?.url
    }

    public func exchangeCode(
        code: String,
        clientId: String,
        codeVerifier: String,
        redirectUri: String = Self.iosRedirectUri
    ) async throws -> SpotifyTokens {
        let params: [(String, String)] = [
            ("grant_type", "authorization_code"),
            ("code", code),
            ("redirect_uri", redirectUri),
            ("client_id", clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
            ("code_verifier", codeVerifier),
        ]
        return try await requestToken(formParams: params, existingRefreshToken: "")
    }

    public func refreshTokens(clientId: String, refreshToken: String) async throws -> SpotifyTokens {
        let params: [(String, String)] = [
            ("grant_type", "refresh_token"),
            ("refresh_token", refreshToken),
            ("client_id", clientId.trimmingCharacters(in: .whitespacesAndNewlines)),
        ]
        return try await requestToken(formParams: params, existingRefreshToken: refreshToken)
    }

    private func requestToken(formParams: [(String, String)], existingRefreshToken: String) async throws -> SpotifyTokens {
        guard let url = URL(string: "https://accounts.spotify.com/api/token") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let bodyStr = formParams.map { k, v in
            let ek = k.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? k
            let ev = v.addingPercentEncoding(withAllowedCharacters: Self.formAllowed) ?? v
            return "\(ek)=\(ev)"
        }.joined(separator: "&")
        req.httpBody = Data(bodyStr.utf8)

        let (data, resp) = try await URLSession.shared.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let access = root["access_token"] as? String, !access.isEmpty else {
            let raw = String(data: data, encoding: .utf8) ?? "HTTP \(status)"
            throw NSError(domain: "SpotifyAuth", code: status, userInfo: [NSLocalizedDescriptionKey: "Spotify token error (HTTP \(status)): \(String(raw.prefix(140)))"])
        }
        let refresh = (root["refresh_token"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? existingRefreshToken
        let expiresIn = (root["expires_in"] as? NSNumber)?.int64Value ?? 3600
        let expiresAtMs = Int64(Date().timeIntervalSince1970 * 1000) + expiresIn * 1000
        return SpotifyTokens(accessToken: access, refreshToken: refresh, expiresAtMs: expiresAtMs)
    }

    public struct SpotifySearchCandidate: Sendable, Equatable {
        public let trackId: String
        public let title: String
        public let artist: String
        public let popularity: Int

        public init(trackId: String, title: String, artist: String, popularity: Int = 50) {
            self.trackId = trackId
            self.title = title
            self.artist = artist
            self.popularity = popularity
        }
    }

    public struct SpotifySearchResult: Sendable {
        public let track: SpotifyTrackResolved?
        public let diagnostic: String?

        public init(track: SpotifyTrackResolved?, diagnostic: String? = nil) {
            self.track = track
            self.diagnostic = diagnostic
        }
    }

    /// Official Spotify `/v1/search` with quoted `track:"..." artist:"..."` + unquoted fallback (strips literal "by"),
    /// fetches up to 10 candidates, strictly verifies title + artist match, and surfaces exact HTTP diagnostics.
    public func searchTrackDetailed(query: String, accessToken: String) async -> SpotifySearchResult {
        let (rawTitle, rawArtist) = Self.splitTitleAndArtist(query)
        let qTitle = rawTitle.replacingOccurrences(of: "\"", with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        let qArtist = rawArtist.replacingOccurrences(of: "\"", with: "").trimmingCharacters(in: .whitespacesAndNewlines)
        var queriesToTry: [String] = []
        if !qArtist.isEmpty {
            queriesToTry.append("track:\"\(qTitle)\" artist:\"\(qArtist)\"")
            queriesToTry.append("\(qTitle) \(qArtist)")
        } else {
            queriesToTry.append(qTitle)
        }

        var collected: [SpotifySearchCandidate] = []
        var seenIds: Set<String> = []
        var lastError: String?

        for q in queriesToTry {
            let (batch, err) = await rawSearchTracks(q: q, accessToken: accessToken, limit: 10)
            if let err { lastError = err }
            for item in batch where seenIds.insert(item.trackId).inserted {
                collected.append(item)
            }
            if let verified = Self.pickBestCandidate(query: query, candidates: collected, minScore: 95) {
                return SpotifySearchResult(track: verified, diagnostic: nil)
            }
        }
        if let verified = Self.pickBestCandidate(query: query, candidates: collected, minScore: 65) {
            return SpotifySearchResult(track: verified, diagnostic: nil)
        }
        return SpotifySearchResult(track: nil, diagnostic: lastError)
    }

    public func searchTrack(query: String, accessToken: String) async throws -> SpotifyTrackResolved? {
        await searchTrackDetailed(query: query, accessToken: accessToken).track
    }

    private func rawSearchTracks(q: String, accessToken: String, limit: Int) async -> ([SpotifySearchCandidate], String?) {
        var comps = URLComponents(string: "https://api.spotify.com/v1/search")
        comps?.queryItems = [
            URLQueryItem(name: "q", value: q),
            URLQueryItem(name: "type", value: "track"),
            URLQueryItem(name: "limit", value: String(limit)),
        ]
        guard let url = comps?.url else { return ([], "Invalid search URL") }
        var req = URLRequest(url: url)
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.timeoutInterval = 8
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard (200...299).contains(code) else {
                let raw = String(data: data, encoding: .utf8) ?? ""
                return ([], "Spotify search HTTP \(code): \(String(raw.prefix(110)))")
            }
            guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let tracks = root["tracks"] as? [String: Any],
                  let items = tracks["items"] as? [[String: Any]] else {
                return ([], "Unexpected Spotify search response")
            }
            let mapped = items.compactMap { item -> SpotifySearchCandidate? in
                guard let id = item["id"] as? String, !id.isEmpty,
                      let title = item["name"] as? String, !title.isEmpty else {
                    return nil
                }
                let artists = (item["artists"] as? [[String: Any]] ?? [])
                    .compactMap { $0["name"] as? String }
                    .joined(separator: ", ")
                let pop = (item["popularity"] as? NSNumber)?.intValue ?? 50
                return SpotifySearchCandidate(trackId: id, title: title, artist: artists, popularity: pop)
            }
            return (mapped, nil)
        } catch {
            return ([], "Spotify network error: \(error.localizedDescription)")
        }
    }

    public static func splitTitleAndArtist(_ raw: String) -> (title: String, artist: String) {
        let cleaned = raw
            .replacingOccurrences(of: #"(?i)\s+(?:on|in|using)\s+(?:spotify|apple\s+music|youtube\s+music)\b.*$"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: CharacterSet(charactersIn: " .?!,\"'"))
        if let byRange = cleaned.range(of: #"\s+by\s+"#, options: [.regularExpression, .caseInsensitive]) {
            let t = String(cleaned[..<byRange.lowerBound]).trimmingCharacters(in: .whitespacesAndNewlines)
            let a = String(cleaned[byRange.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
            if !t.isEmpty && !a.isEmpty { return (t, a) }
        }
        return (cleaned, "")
    }

    public static func pickBestCandidate(
        query: String,
        candidates: [SpotifySearchCandidate],
        minScore: Int = 65
    ) -> SpotifyTrackResolved? {
        let (rawTitle, rawArtist) = splitTitleAndArtist(query)
        let qTitle = normalize(rawTitle)
        let qTitleCollapsed = qTitle.replacingOccurrences(of: " ", with: "")
        let qArtist = normalize(rawArtist)
        let qTitleTokens = qTitle.split(separator: " ").map(String.init).filter { !$0.isEmpty }
        let qArtistTokens = qArtist.split(separator: " ").map(String.init).filter { !$0.isEmpty }
        let qAllTokens = normalize("\(rawTitle) \(rawArtist)").split(separator: " ").map(String.init).filter { !$0.isEmpty }
        let wantsVariant = ["karaoke", "instrumental", "remix", "sped up", "slowed", "acoustic", "live", "cover"]
            .contains { qTitle.contains($0) }

        var best: (SpotifyTrackResolved, Int)?
        for c in candidates {
            let cTitle = normalize(c.title)
            let cBase = normalize(c.title.components(separatedBy: "(").first?.components(separatedBy: " - ").first ?? c.title)
            let cCollapsed = cTitle.replacingOccurrences(of: " ", with: "")
            let cBaseCollapsed = cBase.replacingOccurrences(of: " ", with: "")
            let cArtist = normalize(c.artist)
            let cCombined = "\(cTitle) \(cArtist)"

            var score = 0
            // 1. Title match scoring
            var titleMatched = false
            if cTitle == qTitle || cBase == qTitle || cCollapsed == qTitleCollapsed || cBaseCollapsed == qTitleCollapsed {
                score += 120
                titleMatched = true
            } else if cTitle.hasPrefix(qTitle + " ") || cBase.hasPrefix(qTitle + " ") {
                score += 95
                titleMatched = true
            } else if !qTitleTokens.isEmpty {
                let hitCount = qTitleTokens.filter { tok in
                    cTitle.range(of: #"\b"# + NSRegularExpression.escapedPattern(for: tok) + #"\b"#, options: .regularExpression) != nil
                }.count
                if hitCount == qTitleTokens.count {
                    score += 85
                    titleMatched = true
                } else if qArtist.isEmpty && qAllTokens.count >= 2 && qAllTokens.allSatisfy({ cCombined.contains($0) }) {
                    // Query like "Isa Lang Arthur Nery" without "by" — must run BEFORE partial hitCount!
                    score += 110
                    titleMatched = true
                } else if qArtist.isEmpty && cArtist == qTitle {
                    // User asked for an artist name directly (e.g. "play Arthur Nery")
                    score += 90
                    titleMatched = true
                } else if hitCount * 2 >= qTitleTokens.count && qTitleTokens.count >= 2 {
                    score += 45
                    titleMatched = true
                }
            }

            if !titleMatched {
                score -= 90
            }

            // 2. Explicit artist match verification
            if !qArtist.isEmpty {
                let artistHit = cArtist == qArtist || cArtist.contains(qArtist) || qArtist.contains(cArtist) ||
                    (!qArtistTokens.isEmpty && qArtistTokens.allSatisfy { cArtist.contains($0) })
                if artistHit {
                    score += 110
                } else {
                    score -= 130 // Hard reject wrong artist when user explicitly specified "by <Artist>"
                }
            }

            // 3. Penalize karaoke/cover/sped-up versions unless requested
            if !wantsVariant {
                let variantNoise = ["karaoke", "instrumental", "sped up", "slowed", "tribute", "cover", "8d audio"]
                if variantNoise.contains(where: { cTitle.contains($0) || cArtist.contains($0) }) {
                    score -= 65
                }
            }

            // 4. Mild popularity tie-breaker (0..10) so official studio master wins over re-uploads
            score += min(10, max(0, c.popularity / 10))

            if score >= minScore && score > (best?.1 ?? Int.min) {
                best = (SpotifyTrackResolved(trackId: c.trackId, title: c.title, artist: c.artist, source: "spotify-api"), score)
            }
        }
        return best?.0
    }

    private static func normalize(_ s: String) -> String {
        s.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US_POSIX"))
            .replacingOccurrences(of: #"[^a-z0-9\s]+"#, with: " ", options: .regularExpression)
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// Calls `PUT /v1/me/player/play` to immediately autoplay the exact track on the user's Spotify device.
    public func playTrackUri(track: SpotifyTrackResolved, accessToken: String, deviceId: String? = nil) async -> SpotifyAutoplayOutcome {
        var urlStr = "https://api.spotify.com/v1/me/player/play"
        if let deviceId, !deviceId.isEmpty,
           let enc = deviceId.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
            urlStr += "?device_id=\(enc)"
        }
        guard let url = URL(string: urlStr) else { return .failed("Invalid Spotify play URL.") }
        var req = URLRequest(url: url)
        req.httpMethod = "PUT"
        req.timeoutInterval = 8
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "uris": ["spotify:track:\(track.trackId)"],
        ])

        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            if (200...299).contains(code) {
                return .playingNow(track: track, deviceName: nil)
            }
            if code == 401 { return .authExpired }
            let raw = String(data: data, encoding: .utf8) ?? ""
            if code == 403 && raw.uppercased().contains("PREMIUM") {
                return .premiumRequired(track: track)
            }
            if code == 404 {
                // Check if a known idle device exists we can target directly (with transfer fallback)
                if deviceId == nil, let idle = await findPreferredDevice(accessToken: accessToken) {
                    let retry = await playTrackUri(track: track, accessToken: accessToken, deviceId: idle.id)
                    if case .playingNow(let t, _) = retry {
                        return .playingNow(track: t, deviceName: idle.name)
                    }
                    if await transferPlayback(deviceId: idle.id, accessToken: accessToken) {
                        try? await Task.sleep(nanoseconds: 300_000_000)
                        let retry2 = await playTrackUri(track: track, accessToken: accessToken, deviceId: idle.id)
                        if case .playingNow(let t, _) = retry2 {
                            return .playingNow(track: t, deviceName: idle.name)
                        }
                    }
                }
                return .needsDeviceWake(track: track)
            }
            return .failed("Spotify HTTP \(code): \(String(raw.prefix(120)))")
        } catch {
            return .failed(error.localizedDescription)
        }
    }

    public func transferPlayback(deviceId: String, accessToken: String) async -> Bool {
        guard let url = URL(string: "https://api.spotify.com/v1/me/player") else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "PUT"
        req.timeoutInterval = 6
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: [
            "device_ids": [deviceId],
            "play": false,
        ])
        guard let (_, resp) = try? await URLSession.shared.data(for: req),
              let code = (resp as? HTTPURLResponse)?.statusCode else {
            return false
        }
        return (200...299).contains(code)
    }

    public func findPreferredDevice(accessToken: String) async -> (id: String, name: String)? {
        guard let url = URL(string: "https://api.spotify.com/v1/me/player/devices") else { return nil }
        var req = URLRequest(url: url)
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.timeoutInterval = 6
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              ((resp as? HTTPURLResponse)?.statusCode ?? 0) == 200,
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let devices = root["devices"] as? [[String: Any]] else {
            return nil
        }
        let controllable = devices.filter { ($0["is_restricted"] as? Bool) != true }
        let ordered = controllable.sorted { a, b in
            let aAct = (a["is_active"] as? Bool) == true
            let bAct = (b["is_active"] as? Bool) == true
            if aAct != bAct { return aAct }
            let aPhone = (a["type"] as? String ?? "").lowercased() == "smartphone"
            let bPhone = (b["type"] as? String ?? "").lowercased() == "smartphone"
            return aPhone && !bPhone
        }
        guard let first = ordered.first,
              let id = first["id"] as? String, !id.isEmpty else { return nil }
        return (id, first["name"] as? String ?? "Spotify")
    }

    public static func base64UrlEncode(_ data: Data) -> String {
        data.base64EncodedString()
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
            .replacingOccurrences(of: "=", with: "")
    }

    private static let formAllowed: CharacterSet = {
        var cs = CharacterSet.alphanumerics
        cs.insert(charactersIn: "-._~")
        return cs
    }()
}
