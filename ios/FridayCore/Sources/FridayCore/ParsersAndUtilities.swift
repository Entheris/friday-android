import Foundation

public struct ParsedLocalIntent: Sendable, Equatable {
    public let toolName: String
    public let arguments: [String: String]
    public let reason: String

    public init(toolName: String, arguments: [String: String], reason: String) {
        self.toolName = toolName
        self.arguments = arguments
        self.reason = reason
    }
}

public struct ResolvedCalendarDate: Sendable, Equatable {
    public let isoDate: String
    public let fullLabel: String

    public init(isoDate: String, fullLabel: String) {
        self.isoDate = isoDate
        self.fullLabel = fullLabel
    }
}

public enum RelativeDateResolver {
    private static let weekdayMap: [(String, Int)] = [
        ("sunday", 1), ("monday", 2), ("tuesday", 3), ("wednesday", 4),
        ("thursday", 5), ("friday", 6), ("saturday", 7),
    ]

    public static func resolve(from text: String, referenceDate: Date = Date(), calendar: Calendar = .current) -> ResolvedCalendarDate? {
        let lower = text.lowercased()
        let startOfToday = calendar.startOfDay(for: referenceDate)

        var targetDate: Date?
        if lower.contains("day after tomorrow") {
            targetDate = calendar.date(byAdding: .day, value: 2, to: startOfToday)
        } else if lower.contains("tomorrow") {
            targetDate = calendar.date(byAdding: .day, value: 1, to: startOfToday)
        } else if lower.contains("today") || lower.contains("tonight") {
            targetDate = startOfToday
        } else if let inDays = matchFirstInt(in: lower, pattern: #"in\s+(\d{1,2})\s+days?"#) {
            targetDate = calendar.date(byAdding: .day, value: inDays, to: startOfToday)
        } else {
            let forceNextWeek = lower.contains("next ")
            let currentWd = calendar.component(.weekday, from: startOfToday)
            for (name, wd) in weekdayMap {
                if lower.range(of: #"\b"# + name + #"\b"#, options: .regularExpression) != nil {
                    var delta = (wd - currentWd + 7) % 7
                    if delta == 0 || (forceNextWeek && delta < 7) {
                        delta = delta == 0 ? 7 : delta
                    }
                    targetDate = calendar.date(byAdding: .day, value: delta, to: startOfToday)
                    break
                }
            }
        }

        guard let resolved = targetDate else { return nil }
        let isoFmt = DateFormatter()
        isoFmt.calendar = calendar
        isoFmt.locale = Locale(identifier: "en_US_POSIX")
        isoFmt.dateFormat = "yyyy-MM-dd"

        let prettyFmt = DateFormatter()
        prettyFmt.calendar = calendar
        prettyFmt.locale = Locale(identifier: "en_US")
        prettyFmt.dateFormat = "EEEE, MMM d, yyyy"

        return ResolvedCalendarDate(
            isoDate: isoFmt.string(from: resolved),
            fullLabel: prettyFmt.string(from: resolved)
        )
    }

    private static func matchFirstInt(in text: String, pattern: String) -> Int? {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              match.numberOfRanges > 1,
              let range = Range(match.range(at: 1), in: text) else {
            return nil
        }
        return Int(text[range])
    }
}

public enum SafeMathEvaluator {
    public enum MathError: Error, LocalizedError {
        case invalidExpression(String)
        case divisionByZero

        public var errorDescription: String? {
            switch self {
            case .invalidExpression(let msg): return msg
            case .divisionByZero: return "Cannot divide by zero."
            }
        }
    }

    public static func evaluate(_ expression: String) throws -> Double {
        let chars = Array(expression.replacingOccurrences(of: " ", with: ""))
        guard !chars.isEmpty else { throw MathError.invalidExpression("Empty expression.") }
        var index = 0
        let value = try parseExpression(chars, &index)
        guard index == chars.count else {
            throw MathError.invalidExpression("Unexpected token '\(chars[index])'.")
        }
        guard value.isFinite else {
            throw MathError.invalidExpression("Result is not finite.")
        }
        return value
    }

    private static func parseExpression(_ chars: [Character], _ idx: inout Int) throws -> Double {
        var lhs = try parseTerm(chars, &idx)
        while idx < chars.count && (chars[idx] == "+" || chars[idx] == "-") {
            let op = chars[idx]
            idx += 1
            let rhs = try parseTerm(chars, &idx)
            lhs = op == "+" ? lhs + rhs : lhs - rhs
        }
        return lhs
    }

    private static func parseTerm(_ chars: [Character], _ idx: inout Int) throws -> Double {
        var lhs = try parseFactor(chars, &idx)
        while idx < chars.count && (chars[idx] == "*" || chars[idx] == "/") {
            let op = chars[idx]
            idx += 1
            let rhs = try parseFactor(chars, &idx)
            if op == "/" {
                if abs(rhs) < 1e-12 { throw MathError.divisionByZero }
                lhs /= rhs
            } else {
                lhs *= rhs
            }
        }
        return lhs
    }

    private static func parseFactor(_ chars: [Character], _ idx: inout Int) throws -> Double {
        if idx < chars.count && (chars[idx] == "+" || chars[idx] == "-") {
            let sign = chars[idx] == "-" ? -1.0 : 1.0
            idx += 1
            return sign * (try parseFactor(chars, &idx))
        }
        if idx < chars.count && chars[idx] == "(" {
            idx += 1
            let inner = try parseExpression(chars, &idx)
            guard idx < chars.count && chars[idx] == ")" else {
                throw MathError.invalidExpression("Missing closing parenthesis.")
            }
            idx += 1
            return inner
        }
        let start = idx
        var sawDot = false
        while idx < chars.count && (chars[idx].isNumber || (chars[idx] == "." && !sawDot)) {
            if chars[idx] == "." { sawDot = true }
            idx += 1
        }
        guard idx > start, let number = Double(String(chars[start..<idx])) else {
            throw MathError.invalidExpression("Invalid number in expression.")
        }
        return number
    }
}

public enum WakeWordMatcher {
    public static func extractWakeCommand(from transcript: String, wakePhrase: String = "hey friday") -> (matched: Bool, command: String) {
        let clean = transcript.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return (false, "") }

        let pattern = #"(?i)\b(?:(?:hey|ok|okay|hi|yo|hello|a)\s+(?:friday|fry\s*day|fridays|frida|freiday|friendly|fried|freddy)|(?:friday|fry\s*day|fridays))\b[\s,.:;!\-]*"#
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: clean, range: NSRange(clean.startIndex..., in: clean)),
              let range = Range(match.range, in: clean) else {
            return (false, "")
        }

        var after = String(clean[range.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
        let leadingRegex = try? NSRegularExpression(pattern: "^" + pattern)
        for _ in 0..<4 {
            guard !after.isEmpty,
                  let lr = leadingRegex,
                  let m = lr.firstMatch(in: after, range: NSRange(after.startIndex..., in: after)),
                  let r = Range(m.range, in: after) else {
                break
            }
            after = String(after[r.upperBound...]).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        if after.range(of: #"^(?i)(?:hey|hi|hello|yo|ok|okay|um|uh|please)[\s,.:;!\-]*$"#, options: .regularExpression) != nil {
            after = ""
        }
        return (true, after)
    }
}

public struct LocalIntentParser: Sendable {
    private static let nonMusicTargets: Set<String> = [
        "valorant", "dota", "dota 2", "league", "league of legends", "lol", "cs2",
        "minecraft", "roblox", "chess", "poker", "piano", "guitar", "games", "game",
        "the game", "it", "this", "that", "something", "anything", "youtube", "netflix",
    ]

    public init() {}

    public func parse(_ input: String) -> ParsedLocalIntent? {
        var raw = stripLeading(input.trimmingCharacters(in: .whitespacesAndNewlines),
                               pattern: #"(?i)^(?:hey\s+|ok\s+|okay\s+|hi\s+)?friday\s*[,:;\-!\s]+"#)
        for _ in 0..<3 {
            let next = stripLeading(raw, pattern: #"(?i)^(?:(?:can|could|would|will)\s+you\s+|please\s+|kindly\s+|go\s+ahead\s+and\s+|help\s+me\s+)"#)
            if next == raw { break }
            raw = next
        }
        guard !raw.isEmpty else { return nil }
        let lower = raw.lowercased()
        let lowerNoPunct = lower.trimmingCharacters(in: CharacterSet(charactersIn: ".?!, "))

        // 1. Memory save
        if let body = captureGroup(in: raw, pattern: #"(?i)^remember\s+(?:that\s+)?(.+)$"#, group: 1) {
            let parts = body.components(separatedBy: " is ")
            let key = parts.count >= 2 ? parts[0].trimmingCharacters(in: .whitespaces) : "fact_\(Int(Date().timeIntervalSince1970) % 10000)"
            let value = parts.count >= 2 ? parts.dropFirst().joined(separator: " is ").trimmingCharacters(in: .whitespaces) : body
            return ParsedLocalIntent(toolName: FridayToolName.saveMemory, arguments: ["key": key, "value": value], reason: "Memory save")
        }

        if ["what do you remember", "show memory", "list memory", "my memory"].contains(lowerNoPunct) ||
            lowerNoPunct.hasPrefix("what do you remember") {
            return ParsedLocalIntent(toolName: FridayToolName.searchMemory, arguments: ["query": ""], reason: "Memory recall")
        }

        // 2. Notes
        if let title = captureGroup(in: raw, pattern: #"(?i)^(?:add\s+a?\s*note|take\s+a?\s*note|note\s+down|remind\s+me\s+to)\s*[,:;\-\.]*\s*(.+)$"#, group: 1) {
            let clean = title.trimmingCharacters(in: CharacterSet(charactersIn: ".; "))
            if !clean.isEmpty {
                return ParsedLocalIntent(toolName: FridayToolName.addNote, arguments: ["title": clean], reason: "Quick note")
            }
        }
        if ["list notes", "show my notes", "my notes", "read my notes"].contains(lowerNoPunct) {
            return ParsedLocalIntent(toolName: FridayToolName.listNotes, arguments: [:], reason: "List notes")
        }

        // 3. Calculator
        if let expr = captureGroup(in: lower, pattern: #"^(?:calculate|compute|what\s+is|eval)\s+([0-9+\-*/().\s]+)\??$"#, group: 1),
           expr.contains(where: { "+-*/".contains($0) }) {
            return ParsedLocalIntent(toolName: FridayToolName.calculate, arguments: ["expression": expr.trimmingCharacters(in: .whitespaces)], reason: "Arithmetic")
        }

        // 4. Time / Date / Device Status
        if ["what time is it", "what's the time", "whats the time", "current time", "time", "date", "what's the date", "what date is it"].contains(lowerNoPunct) {
            return ParsedLocalIntent(toolName: FridayToolName.deviceStatus, arguments: [:], reason: "Clock & device status")
        }

        // 4b. Open App ("open Spotify", "launch Discord", "open Instagram please")
        if let appName = captureGroup(in: raw, pattern: #"(?i)^(?:open|launch|start)\s+(?:the\s+)?([A-Za-z0-9\s.+\-]{2,32})(?:\s+app)?(?:\s+(?:please|now|for\s+me|po))*[\s.!?]*$"#, group: 1) {
            let cleanedApp = cleanMusicTail(appName)
            let appLower = cleanedApp.lowercased()
            let blockedWords = ["a ", "the ", "my ", "up ", "new ", "chat", "note", "notes", "weather", "news"]
            if !cleanedApp.isEmpty && !blockedWords.contains(where: { appLower.hasPrefix($0) || appLower == $0 }) && cleanedApp.split(separator: " ").count <= 3 {
                return ParsedLocalIntent(toolName: FridayToolName.openApp, arguments: ["app_name": cleanedApp], reason: "Open iOS app")
            }
        }

        // 4c. Run Apple Shortcut ("run shortcut Morning Routine")
        if let sc = captureGroup(in: raw, pattern: #"(?i)^(?:run|trigger|execute)\s+(?:the\s+)?(?:apple\s+)?shortcut\s+(.+?)[\s.!?]*$"#, group: 1) {
            let cleanedSc = cleanMusicTail(sc)
            if !cleanedSc.isEmpty {
                return ParsedLocalIntent(toolName: FridayToolName.runShortcut, arguments: ["name": cleanedSc], reason: "Apple Shortcut")
            }
        }

        // 5. Play music ("play Multo on Spotify", "Spotify play Isa Lang by Arthur Nery", "can you play me the song Mr lover man")
        if let spLead = captureGroup(in: raw, pattern: #"(?i)^(?:spotify|apple\s+music|youtube\s+music)\s*[,:;\-\s]+(?:play|put\s+on|queue)\s+(?:me\s+)?(?:the\s+song\s+|song\s+)?(.+?)[\s.!?]*$"#, group: 1) {
            let song = cleanMusicTail(spLead)
            let app = lower.hasPrefix("apple") ? "Apple Music" : (lower.hasPrefix("youtube") ? "YouTube Music" : "Spotify")
            if !song.isEmpty {
                return ParsedLocalIntent(toolName: FridayToolName.playMusic, arguments: ["query": song, "app": app], reason: "App-prefixed song playback")
            }
        }
        if let m = captureGroups(in: raw, pattern: #"(?i)^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:the\s+song\s+|a\s+song\s+|song\s+|the\s+track\s+|track\s+|music\s+)?(.+?)\s+(?:on|in|using)\s+(spotify|apple\s+music|youtube\s+music|music)(?:\s+(?:please|now|for\s+me|po))*[\s.!?]*$"#),
           m.count >= 2 {
            let song = cleanMusicTail(m[0])
            let app = m[1].trimmingCharacters(in: .whitespacesAndNewlines)
            if !song.isEmpty {
                return ParsedLocalIntent(toolName: FridayToolName.playMusic, arguments: ["query": song, "app": app], reason: "Music playback on app")
            }
        }
        if let m = captureGroups(in: raw, pattern: #"(?i)^(?:play|put\s+on|queue)\s+(?:me\s+)?(?:(?:the\s+song|a\s+song|song|the\s+track|track|music)\s+([\p{L}\p{N}\s'",&.\-]+)|([\p{L}\p{N}\s'",&.\-]{2,48}\s+by\s+[\p{L}\p{N}\s'",&.\-]{2,40}))[\s.!?]*$"#) {
            let q = cleanMusicTail(m.first(where: { !$0.isEmpty }) ?? "")
            if !q.isEmpty {
                return ParsedLocalIntent(toolName: FridayToolName.playMusic, arguments: ["query": q], reason: "Song playback")
            }
        }
        if let direct = captureGroup(in: raw, pattern: #"(?i)^(?:play|put\s+on)\s+(?:me\s+)?([\p{L}\p{N}][\p{L}\p{N}\s'",&.\-]{1,50})[\s.!?]*$"#, group: 1) {
            let cand = cleanMusicTail(direct)
            let cl = cand.lowercased()
            let words = cl.split(separator: " ")
            let blocked = cl.isEmpty || words.count > 7 || Self.nonMusicTargets.contains(cl) ||
                cl.hasPrefix("a game") || cl.hasPrefix("with ") || cl.contains("video")
            if !blocked {
                return ParsedLocalIntent(toolName: FridayToolName.playMusic, arguments: ["query": cand], reason: "Direct song playback")
            }
        }

        // 6. Weather
        if let cityMatch = captureGroups(in: raw, pattern: #"(?i)^(?:what(?:'s| is)\s+the\s+)?weather(?:\s+(?:in|for|at)\s+([A-Za-z\s,\-]{2,48}))?\??$"#) {
            let rawCity = cityMatch.first ?? ""
            let cleanedCity = rawCity.replacingOccurrences(
                of: #"(?i)(?:\s+(?:right\s+now|currently|today|tonight|tomorrow|now|please|po))+\s*$"#,
                with: "",
                options: .regularExpression
            ).trimmingCharacters(in: CharacterSet(charactersIn: ",. "))
            var args: [String: String] = [:]
            if !cleanedCity.isEmpty { args["city"] = cleanedCity }
            return ParsedLocalIntent(toolName: FridayToolName.getWeather, arguments: args, reason: "Weather query")
        }

        // 7. World Monitor / PH news
        if lower.contains("world monitor") || lower.contains("philippines news") || lower.contains("philippine news") ||
            lower.contains("ph news") || lower.contains("balita") || lowerNoPunct == "daily briefing" || lowerNoPunct == "news" {
            return ParsedLocalIntent(toolName: FridayToolName.worldMonitor, arguments: [:], reason: "News briefing")
        }

        // 8. Live Valorant matches / scores & Gaming free drops
        if lower.range(of: #"\bvalorant\b"#, options: .regularExpression) != nil &&
            lower.range(of: #"\b(live|score|scores|match|matches|today|now|patch|upcoming|result|results|vct|prx|loud|envy|sen|fnatic)\b"#, options: .regularExpression) != nil {
            let team = raw.replacingOccurrences(
                of: #"(?i)\b(what|whats|what's|are|is|the|live|valorant|match|matches|score|scores|today|now|ongoing|right|currently|update|updates|check|tell|me|about|for|in)\b"#,
                with: "",
                options: .regularExpression
            ).trimmingCharacters(in: CharacterSet(charactersIn: " ,.?!"))
            return ParsedLocalIntent(toolName: FridayToolName.valorantEsports, arguments: team.isEmpty ? [:] : ["team": team], reason: "Live Valorant scores")
        }

        if lower.range(of: #"\b(free\s+pc\s+games?|free\s+games?|game\s+giveaways?|gaming\s+drops?)\b"#, options: .regularExpression) != nil {
            return ParsedLocalIntent(toolName: FridayToolName.gamingCommunity, arguments: [:], reason: "Free game drops")
        }

        return nil
    }

    private func cleanMusicTail(_ s: String) -> String {
        s.trimmingCharacters(in: CharacterSet(charactersIn: ".?!, "))
            .replacingOccurrences(of: #"(?i)(?:\s+(?:please|for\s+me|right\s+now|now|po))+\s*$"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func stripLeading(_ text: String, pattern: String) -> String {
        text.replacingOccurrences(of: pattern, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func captureGroup(in text: String, pattern: String, group: Int) -> String? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)),
              match.numberOfRanges > group,
              let r = Range(match.range(at: group), in: text) else {
            return nil
        }
        return String(text[r]).trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func captureGroups(in text: String, pattern: String) -> [String]? {
        guard let regex = try? NSRegularExpression(pattern: pattern),
              let match = regex.firstMatch(in: text, range: NSRange(text.startIndex..., in: text)) else {
            return nil
        }
        var out: [String] = []
        for idx in 1..<match.numberOfRanges {
            if let r = Range(match.range(at: idx), in: text) {
                out.append(String(text[r]).trimmingCharacters(in: .whitespacesAndNewlines))
            } else {
                out.append("")
            }
        }
        return out
    }
}
