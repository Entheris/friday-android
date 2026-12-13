import Foundation

public struct FridayBrainResponse: Sendable {
    public let message: FridayChatMessage
    public let effect: FridayActionEffect

    public init(message: FridayChatMessage, effect: FridayActionEffect = FridayActionEffect()) {
        self.message = message
        self.effect = effect
    }
}

public protocol FridayLocalToolDelegate: Sendable {
    func saveMemory(key: String, value: String) async -> String
    func searchMemory(query: String) async -> String
    func addNote(title: String) async -> String
    func listNotes() async -> String
    func deviceStatusSummary() async -> String
    func currentDeviceLocation() async -> (lat: Double, lon: Double, label: String)?
    func validSpotifyAccessToken() async -> String?
    func wakeSpotifyAndPlay(track: SpotifyTrackResolved) async
    func reportSpotifyDiagnostic(_ message: String) async
    func didAutoSelectGeminiModel(_ model: String) async
}

public extension FridayLocalToolDelegate {
    func currentDeviceLocation() async -> (lat: Double, lon: Double, label: String)? { nil }
    func validSpotifyAccessToken() async -> String? { nil }
    func wakeSpotifyAndPlay(track: SpotifyTrackResolved) async {}
    func reportSpotifyDiagnostic(_ message: String) async {}
    func didAutoSelectGeminiModel(_ model: String) async {}
}

/// Core cross-platform Swift reasoning orchestrator mirroring FRIDAY Android:
/// - 0ms LocalIntentParser fast-path (Spotify autoplay, weather, calculator, notes, memory, clock)
/// - Low-latency Gemini REST API (`thinkingBudget: 0`, parallel function calling, guaranteed pure-text synthesis)
/// - OpenAI-compatible BYOK engine + Offline Local Mode
public actor FridayBrain {
    private let integrations: FridayLiveIntegrations
    private let spotifyConnect = SpotifyConnectClient()
    private let parser = LocalIntentParser()
    private let session: URLSession
    private var cachedLiveGeminiModels: [String] = []
    private var modelsRejectingThinkingConfig: Set<String> = []

    public static let presetGeminiModels: [String] = [
        "gemini-flash-latest",
        "gemini-3.5-flash-lite",
        "gemini-3.5-flash",
        "gemini-3.8-flash",
        "gemini-3.1-flash-lite",
        "gemini-3-flash-preview",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
    ]

    private static let excludedGeminiTokens: [String] = [
        "embedding", "imagen", "veo", "aqa", "tts", "-image", "image-", "-live",
        "computer-use", "robotics", "gemma", "learnlm", "vision", "audio",
        "translate", "gemini-1.0", "gemini-1.5", "pro-vision", "deep-research",
        "exp-03", "exp-08",
    ]

    public init(integrations: FridayLiveIntegrations = FridayLiveIntegrations(), session: URLSession? = nil) {
        self.integrations = integrations
        if let session {
            self.session = session
        } else {
            let cfg = URLSessionConfiguration.default
            cfg.timeoutIntervalForRequest = 24
            cfg.timeoutIntervalForResource = 35
            self.session = URLSession(configuration: cfg)
        }
    }

    public func buildGreeting(settings: FridaySettings, weather: WeatherSummary?, openNotesCount: Int) -> String {
        let nick = settings.userNickname.trimmingCharacters(in: .whitespaces).isEmpty ? "boss" : settings.userNickname
        let detectedCity = weather?.locationLabel.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces)
        let fallbackCity = settings.defaultCity.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces) ?? "Bacolod"
        let city = (detectedCity?.isEmpty == false ? detectedCity! : fallbackCity)
        let weatherTag = weather.map { " \(city) is \(Int($0.temperatureC.rounded()))° and \($0.condition.lowercased())." } ?? ""
        let notesTag = openNotesCount > 0 ? " You've got \(openNotesCount) open \(openNotesCount == 1 ? "note" : "notes")." : ""
        let hour = Calendar.current.component(.hour, from: Date())
        switch hour {
        case 0...4: return "Late session, \(nick).\(weatherTag)\(notesTag) What are we diving into?"
        case 5...11: return "Good morning, \(nick).\(weatherTag)\(notesTag) Ready for your briefing?"
        case 12...17: return "Good afternoon, \(nick).\(weatherTag)\(notesTag) What's next on deck?"
        default: return "Good evening, \(nick).\(weatherTag)\(notesTag) Systems are sharp — what do you need?"
        }
    }

    public func handleTurn(
        prompt: String,
        sessionId: String,
        history: [FridayChatMessage],
        memoryFacts: [FridayMemoryFact],
        notes: [FridayNoteItem],
        settings: FridaySettings,
        geminiApiKey: String?,
        openAiApiKey: String?,
        localDelegate: FridayLocalToolDelegate,
        onStatus: @Sendable (String) async -> Void
    ) async -> FridayBrainResponse {
        let clean = prompt.trimmingCharacters(in: .whitespacesAndNewlines)

        // Step 1: Deterministic fast-path (0ms LLM bypass for Spotify, calculator, notes, memory, clock, weather, news)
        if let local = parser.parse(clean) {
            await onStatus(friendlyCue(for: local.toolName, nick: settings.userNickname))
            let start = Date()
            let (summary, effect) = await executeTool(
                name: local.toolName,
                arguments: local.arguments,
                settings: settings,
                localDelegate: localDelegate
            )
            let durMs = Int(Date().timeIntervalSince(start) * 1000)
            let trace = FridayToolTrace(toolName: local.toolName, status: "OK", durationMs: durMs, outputPreview: String(summary.prefix(160)))
            return FridayBrainResponse(
                message: FridayChatMessage(
                    sessionId: sessionId,
                    role: .assistant,
                    content: summary,
                    toolTrace: [trace],
                    modelUsed: "local-fast-path"
                ),
                effect: effect
            )
        }

        // Step 2: Provider routing
        switch settings.provider {
        case .offlineOnly:
            return FridayBrainResponse(
                message: FridayChatMessage(
                    sessionId: sessionId,
                    role: .assistant,
                    content: "Offline local mode is active. Local tools (Spotify playback, weather, notes, memory, calculator, clock) work offline or without an AI key; add a Gemini or OpenAI-compatible key in Settings for open-ended reasoning.",
                    modelUsed: "offline-local"
                )
            )
        case .openAiCompatible:
            return await runOpenAiTurn(
                prompt: clean,
                sessionId: sessionId,
                history: history,
                memoryFacts: memoryFacts,
                notes: notes,
                settings: settings,
                apiKey: openAiApiKey ?? ""
            )
        case .gemini:
            return await runGeminiTurn(
                prompt: clean,
                sessionId: sessionId,
                history: history,
                memoryFacts: memoryFacts,
                notes: notes,
                settings: settings,
                apiKey: geminiApiKey ?? "",
                localDelegate: localDelegate,
                onStatus: onStatus
            )
        }
    }

    // MARK: - Gemini Function-Calling Loop + Guaranteed Pure-Text Synthesis
    private func runGeminiTurn(
        prompt: String,
        sessionId: String,
        history: [FridayChatMessage],
        memoryFacts: [FridayMemoryFact],
        notes: [FridayNoteItem],
        settings: FridaySettings,
        apiKey: String,
        localDelegate: FridayLocalToolDelegate,
        onStatus: @Sendable (String) async -> Void
    ) async -> FridayBrainResponse {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            return FridayBrainResponse(
                message: FridayChatMessage(
                    sessionId: sessionId,
                    role: .assistant,
                    content: "Gemini API key is not configured yet. Open Settings → AI Engine to paste your Google AI Studio key (stored encrypted in your iPhone Keychain). Local commands like \"Play Multo on Spotify\", \"weather in Bacolod\", and \"add a note\" already work right away!",
                    modelUsed: "unconfigured"
                )
            )
        }

        var activeModel = settings.geminiModel
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression)
        if activeModel.isEmpty { activeModel = FridaySettings.defaultGeminiModel }

        let sysPrompt = buildSystemPrompt(settings: settings, memoryFacts: memoryFacts, notes: notes)
        var traces: [FridayToolTrace] = []
        var gatheredEvidence: [(String, String)] = []
        var effect = FridayActionEffect()
        var toolRounds: [([String: Any], [[String: Any]])] = []

        for round in 0..<3 {
            let (result, resolvedModel) = await callGeminiWithFailover(
                apiKey: key,
                initialModel: activeModel,
                systemPrompt: sysPrompt,
                history: history,
                userPrompt: prompt,
                toolRounds: toolRounds,
                includeTools: true,
                localDelegate: localDelegate,
                onStatus: onStatus
            )
            activeModel = resolvedModel
            switch result {
            case .text(let answer):
                return FridayBrainResponse(
                    message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: answer, toolTrace: traces, modelUsed: "gemini/\(activeModel)"),
                    effect: effect
                )
            case .error(_, let errMsg):
                return FridayBrainResponse(
                    message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: "Couldn't reach Gemini: \(errMsg)", toolTrace: traces, modelUsed: "gemini/\(activeModel)", isError: true),
                    effect: effect
                )
            case .toolCalls(let rawModelContent, let calls):
                if let first = calls.first {
                    await onStatus(friendlyCue(for: first.name, nick: settings.userNickname))
                }
                var responseParts: [[String: Any]] = []
                for call in calls {
                    let start = Date()
                    let (out, callEffect) = await executeTool(name: call.name, arguments: call.arguments, settings: settings, localDelegate: localDelegate)
                    if callEffect.openURL != nil { effect = callEffect }
                    let ms = Int(Date().timeIntervalSince(start) * 1000)
                    traces.append(FridayToolTrace(toolName: call.name, status: "OK", durationMs: ms, outputPreview: String(out.prefix(160))))
                    gatheredEvidence.append((call.name, out))
                    responseParts.append([
                        "functionResponse": [
                            "name": call.name,
                            "response": ["status": "ok", "result": out],
                        ],
                    ])
                }

                // Direct-action single-round fast-finish for instant music/app/shortcut actions
                let directFastTools: Set<String> = [FridayToolName.playMusic, FridayToolName.openApp, FridayToolName.runShortcut]
                if calls.count == 1 && directFastTools.contains(calls[0].name), let summary = gatheredEvidence.last?.1 {
                    return FridayBrainResponse(
                        message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: summary, toolTrace: traces, modelUsed: "gemini/\(activeModel)+fast"),
                        effect: effect
                    )
                }
                toolRounds.append((rawModelContent, responseParts))
                _ = round
            }
        }

        // Guaranteed pure-text final synthesis pass (never fails with "ran out of tool steps"!)
        await onStatus("Synthesizing verified answer…")
        let evidenceText = gatheredEvidence.enumerated().map { idx, pair in
            "[Check \(idx + 1): \(pair.0)]\n\(String(pair.1.prefix(1400)))"
        }.joined(separator: "\n\n")
        let synthPrompt = "The user asked: \"\(prompt)\"\n\nVerified live tool results:\n\(evidenceText)\n\nGive a crisp, direct FRIDAY answer grounded strictly in the verified results above."
        let (synth, synthModel) = await callGeminiWithFailover(
            apiKey: key,
            initialModel: activeModel,
            systemPrompt: sysPrompt,
            history: history,
            userPrompt: synthPrompt,
            toolRounds: [],
            includeTools: false,
            localDelegate: localDelegate,
            onStatus: onStatus
        )
        if case .text(let answer) = synth {
            return FridayBrainResponse(
                message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: answer, toolTrace: traces, modelUsed: "gemini/\(synthModel)"),
                effect: effect
            )
        }
        return FridayBrainResponse(
            message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: evidenceText.isEmpty ? "No answer returned." : evidenceText, toolTrace: traces, modelUsed: "gemini/\(synthModel)"),
            effect: effect
        )
    }

    private enum GeminiCallOutcome {
        case text(String)
        case toolCalls([String: Any], [(name: String, arguments: [String: String])])
        case error(statusCode: Int, message: String)
    }

    /// Lists live chat-compatible Gemini models available for the user's API key, ranked with fast Flash models first.
    public func fetchAvailableGeminiModels(apiKey: String) async throws -> [String] {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else {
            throw NSError(domain: "FridayGemini", code: 401, userInfo: [NSLocalizedDescriptionKey: "Paste your Gemini API key first."])
        }
        guard let url = URL(string: "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100") else {
            throw URLError(.badURL)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "GET"
        req.setValue(key, forHTTPHeaderField: "x-goog-api-key")
        let (data, resp) = try await session.data(for: req)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(status) else {
            let msg = Self.extractGeminiErrorMessage(from: data) ?? "HTTP \(status)"
            throw NSError(domain: "FridayGemini", code: status, userInfo: [NSLocalizedDescriptionKey: "Couldn't load Gemini models (\(msg))."])
        }
        guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let models = root["models"] as? [[String: Any]] else {
            return []
        }
        let rawNames = models.compactMap { m -> String? in
            guard let name = m["name"] as? String else { return nil }
            let methods = m["supportedGenerationMethods"] as? [String] ?? []
            guard methods.isEmpty || methods.contains("generateContent") else { return nil }
            return name
        }
        let ranked = Self.filterAndRankChatModels(rawNames)
        if !ranked.isEmpty {
            cachedLiveGeminiModels = ranked
        }
        return ranked
    }

    public static func filterAndRankChatModels(_ rawModels: [String]) -> [String] {
        var seen: Set<String> = []
        let cleaned = rawModels
            .map { $0.replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression).trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty && seen.insert($0.lowercased()).inserted }

        let filtered = cleaned.filter { name in
            let l = name.lowercased()
            return l.hasPrefix("gemini-") && !excludedGeminiTokens.contains(where: { l.contains($0) })
        }
        let pool = filtered.isEmpty ? cleaned : filtered
        return pool.sorted { scoreGeminiModel($0) > scoreGeminiModel($1) }
    }

    public static func buildGeminiFallbackChain(excluding failedModel: String, liveModels: [String]) -> [String] {
        let failedNorm = failedModel
            .replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()
        var ordered: [String] = []
        var seen: Set<String> = [failedNorm]
        for candidate in liveModels + presetGeminiModels {
            let clean = candidate
                .replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let key = clean.lowercased()
            if !clean.isEmpty && seen.insert(key).inserted {
                ordered.append(clean)
            }
        }
        return ordered
    }

    private static func scoreGeminiModel(_ name: String) -> Int {
        let l = name.lowercased()
        var score = 0
        if l == "gemini-flash-latest" { score += 360 }
        if l.contains("flash") { score += 220 }
        if l.contains("flash-lite") { score += 15 }
        if l.contains("hydrogen") { score += 160 }
        if l.contains("pro") || l.contains("neon") || l.contains("carbon") || l.contains("argon") { score += 110 }

        if l.hasPrefix("gemini-3") { score += 130 }
        else if l.hasPrefix("gemini-4") { score += 120 }
        else if l.hasPrefix("gemini-2.5") { score += 90 }
        else if l.hasPrefix("gemini-2.0") { score += 60 }

        if !l.contains("preview") && !l.contains("exp") && !l.contains("-00") { score += 30 }
        return score
    }

    public static func extractGeminiErrorMessage(from data: Data) -> String? {
        if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let errObj = root["error"] as? [String: Any],
           let msg = errObj["message"] as? String,
           !msg.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            return msg.trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return nil
    }

    private func callGeminiWithFailover(
        apiKey: String,
        initialModel: String,
        systemPrompt: String,
        history: [FridayChatMessage],
        userPrompt: String,
        toolRounds: [([String: Any], [[String: Any]])],
        includeTools: Bool,
        localDelegate: FridayLocalToolDelegate,
        onStatus: @Sendable (String) async -> Void
    ) async -> (GeminiCallOutcome, String) {
        let first = await callGeminiRest(
            apiKey: apiKey,
            model: initialModel,
            systemPrompt: systemPrompt,
            history: history,
            userPrompt: userPrompt,
            toolRounds: toolRounds,
            includeTools: includeTools
        )
        switch first {
        case .text, .toolCalls:
            return (first, initialModel)
        case .error(let statusCode, let detail):
            // 1. Auto-recover if a Gemini 3.x / newer model rejects `thinkingConfig`
            let lowerDetail = detail.lowercased()
            if statusCode == 400 && (lowerDetail.contains("thinkingconfig") || lowerDetail.contains("thinkingbudget") || lowerDetail.contains("thinking_config")) {
                modelsRejectingThinkingConfig.insert(initialModel.lowercased())
                let retryNoThink = await callGeminiRest(
                    apiKey: apiKey,
                    model: initialModel,
                    systemPrompt: systemPrompt,
                    history: history,
                    userPrompt: userPrompt,
                    toolRounds: toolRounds,
                    includeTools: includeTools,
                    allowThinkingBudget: false
                )
                if case .text = retryNoThink { return (retryNoThink, initialModel) }
                if case .toolCalls = retryNoThink { return (retryNoThink, initialModel) }
            }

            // 2. Auto-recover in plain chat mode if model rejects tools or system_instruction
            if statusCode == 400 && includeTools && (lowerDetail.contains("function calling") || lowerDetail.contains("tool use") || lowerDetail.contains("developer instruction")) {
                let plain = await callGeminiRest(
                    apiKey: apiKey,
                    model: initialModel,
                    systemPrompt: systemPrompt,
                    history: history,
                    userPrompt: userPrompt,
                    toolRounds: [],
                    includeTools: false,
                    inlineSystemPrompt: true
                )
                return (plain, initialModel)
            }

            // 3. Automatic live model discovery & multi-model failover on 404 (retired), 429, 500, 503, 504
            let failoverCodes: Set<Int> = [404, 429, 500, 503, 504]
            if failoverCodes.contains(statusCode) {
                await onStatus("Switching to an active Gemini model…")
                var live = cachedLiveGeminiModels
                if live.isEmpty {
                    live = (try? await fetchAvailableGeminiModels(apiKey: apiKey)) ?? []
                }
                let candidates = Self.buildGeminiFallbackChain(excluding: initialModel, liveModels: live)
                for candidate in candidates.prefix(4) {
                    let attempt = await callGeminiRest(
                        apiKey: apiKey,
                        model: candidate,
                        systemPrompt: systemPrompt,
                        history: history,
                        userPrompt: userPrompt,
                        toolRounds: toolRounds,
                        includeTools: includeTools
                    )
                    switch attempt {
                    case .text, .toolCalls:
                        if statusCode == 404 {
                            await localDelegate.didAutoSelectGeminiModel(candidate)
                        }
                        return (attempt, candidate)
                    case .error(let cCode, let cDetail):
                        let cl = cDetail.lowercased()
                        if cCode == 400 && (cl.contains("thinkingconfig") || cl.contains("thinkingbudget") || cl.contains("thinking_config")) {
                            modelsRejectingThinkingConfig.insert(candidate.lowercased())
                            let retry2 = await callGeminiRest(
                                apiKey: apiKey,
                                model: candidate,
                                systemPrompt: systemPrompt,
                                history: history,
                                userPrompt: userPrompt,
                                toolRounds: toolRounds,
                                includeTools: includeTools,
                                allowThinkingBudget: false
                            )
                            if case .text = retry2 {
                                if statusCode == 404 { await localDelegate.didAutoSelectGeminiModel(candidate) }
                                return (retry2, candidate)
                            }
                            if case .toolCalls = retry2 {
                                if statusCode == 404 { await localDelegate.didAutoSelectGeminiModel(candidate) }
                                return (retry2, candidate)
                            }
                        }
                    }
                }
            }
            return (first, initialModel)
        }
    }

    private func callGeminiRest(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: [FridayChatMessage],
        userPrompt: String,
        toolRounds: [([String: Any], [[String: Any]])],
        includeTools: Bool,
        allowThinkingBudget: Bool = true,
        inlineSystemPrompt: Bool = false
    ) async -> GeminiCallOutcome {
        let cleanModel = model
            .replacingOccurrences(of: #"^models/"#, with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let encodedModel = cleanModel.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed),
              let url = URL(string: "https://generativelanguage.googleapis.com/v1beta/models/\(encodedModel):generateContent") else {
            return .error(statusCode: 0, message: "Invalid Gemini model name '\(cleanModel)'.")
        }

        // Normalize strictly alternating user <-> model turns (merging consecutive same-role messages)
        var mergedHistory: [(role: String, text: String)] = []
        for msg in history.suffix(8) where !msg.isError && !msg.content.isEmpty {
            let role = msg.role == .user ? "user" : "model"
            if mergedHistory.isEmpty && role != "user" { continue }
            if let last = mergedHistory.last, last.role == role {
                mergedHistory[mergedHistory.count - 1] = (role, "\(last.text)\n\(msg.content)")
            } else {
                mergedHistory.append((role, msg.content))
            }
        }
        if mergedHistory.last?.role == "user" {
            mergedHistory.removeLast()
        }

        var contents: [[String: Any]] = mergedHistory.map { ["role": $0.role, "parts": [["text": $0.text]]] }
        let effectivePrompt = inlineSystemPrompt ? "\(systemPrompt)\n\nUser: \(userPrompt)" : userPrompt
        contents.append(["role": "user", "parts": [["text": effectivePrompt]]])
        for (modelContent, userParts) in toolRounds {
            contents.append(modelContent)
            contents.append(["role": "user", "parts": userParts])
        }

        var genCfg: [String: Any] = [
            "temperature": 0.35,
            "maxOutputTokens": 900,
        ]
        let lowerModel = cleanModel.lowercased()
        let supportsThinking = allowThinkingBudget
            && !modelsRejectingThinkingConfig.contains(lowerModel)
            && (lowerModel.hasPrefix("gemini-2.5-flash") || lowerModel.hasPrefix("gemini-3.5-flash"))
        if supportsThinking {
            genCfg["thinkingConfig"] = ["thinkingBudget": toolRounds.isEmpty ? 0 : 128]
        }

        var payload: [String: Any] = [
            "contents": contents,
            "generationConfig": genCfg,
        ]
        if !inlineSystemPrompt {
            payload["system_instruction"] = ["parts": [["text": systemPrompt]]]
        }
        if includeTools {
            payload["tools"] = [["function_declarations": geminiToolDeclarations()]]
        }

        guard let body = try? JSONSerialization.data(withJSONObject: payload) else {
            return .error(statusCode: 0, message: "Failed to encode Gemini payload.")
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue(apiKey, forHTTPHeaderField: "x-goog-api-key")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = body

        do {
            let (data, resp) = try await session.data(for: req)
            let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard (200...299).contains(status) else {
                let parsedMsg = Self.extractGeminiErrorMessage(from: data)
                let fallbackRaw = String(data: data, encoding: .utf8).map { String($0.prefix(160)) } ?? "HTTP \(status)"
                let cleanMsg = parsedMsg ?? fallbackRaw
                let hint = status == 404 ? " Open Control Center → AI Engine and tap Load Models." : ""
                return .error(statusCode: status, message: "HTTP \(status) (\(cleanModel)): \(cleanMsg)\(hint)")
            }
            guard let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let candidates = root["candidates"] as? [[String: Any]],
                  let content = candidates.first?["content"] as? [String: Any],
                  let parts = content["parts"] as? [[String: Any]] else {
                return .error(statusCode: status, message: "Empty Gemini response.")
            }

            var calls: [(String, [String: String])] = []
            var textPieces: [String] = []
            for p in parts {
                if let fc = p["functionCall"] as? [String: Any], let name = fc["name"] as? String {
                    let rawArgs = fc["args"] as? [String: Any] ?? [:]
                    let strArgs = rawArgs.mapValues { "\($0)" }
                    calls.append((name, strArgs))
                } else if (p["thought"] as? Bool) != true, let t = p["text"] as? String, !t.isEmpty {
                    textPieces.append(t)
                }
            }
            if !calls.isEmpty {
                return .toolCalls(content, calls)
            }
            let final = textPieces.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            return final.isEmpty ? .error(statusCode: status, message: "Gemini returned no text.") : .text(final)
        } catch {
            return .error(statusCode: 0, message: error.localizedDescription)
        }
    }

    private func runOpenAiTurn(
        prompt: String,
        sessionId: String,
        history: [FridayChatMessage],
        memoryFacts: [FridayMemoryFact],
        notes: [FridayNoteItem],
        settings: FridaySettings,
        apiKey: String
    ) async -> FridayBrainResponse {
        let base = settings.openAiBaseUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/ "))
        guard let url = URL(string: "\(base)/chat/completions") else {
            return FridayBrainResponse(message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: "Invalid OpenAI Base URL.", isError: true))
        }
        var msgs: [[String: String]] = [["role": "system", "content": buildSystemPrompt(settings: settings, memoryFacts: memoryFacts, notes: notes)]]
        for m in history.suffix(8) where !m.isError {
            msgs.append(["role": m.role == .user ? "user" : "assistant", "content": m.content])
        }
        msgs.append(["role": "user", "content": prompt])

        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        if !apiKey.isEmpty { req.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization") }
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try? JSONSerialization.data(withJSONObject: ["model": settings.openAiModel, "messages": msgs, "temperature": 0.35])

        do {
            let (data, resp) = try await session.data(for: req)
            let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
            guard (200...299).contains(code),
                  let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let choices = root["choices"] as? [[String: Any]],
                  let content = (choices.first?["message"] as? [String: Any])?["content"] as? String else {
                return FridayBrainResponse(message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: "OpenAI-compatible request failed (HTTP \(code)).", isError: true))
            }
            return FridayBrainResponse(message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: content.trimmingCharacters(in: .whitespacesAndNewlines), modelUsed: settings.openAiModel))
        } catch {
            return FridayBrainResponse(message: FridayChatMessage(sessionId: sessionId, role: .assistant, content: "Network error: \(error.localizedDescription)", isError: true))
        }
    }

    // MARK: - Tool Execution
    private func executeTool(
        name: String,
        arguments: [String: String],
        settings: FridaySettings,
        localDelegate: FridayLocalToolDelegate
    ) async -> (String, FridayActionEffect) {
        switch name {
        case FridayToolName.playMusic:
            let query = (arguments["query"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let appHint = (arguments["app"] ?? "").lowercased()
            guard !query.isEmpty else { return ("Tell me what song or artist you want to play.", FridayActionEffect()) }

            // Explicit Apple Music lookup via official iTunes Search API
            if appHint.contains("apple") {
                if let am = await integrations.resolveAppleMusicTrack(query: query) {
                    let byPart = am.artist.isEmpty ? "" : " by \(am.artist)"
                    return (
                        "Opening \"\(am.title)\"\(byPart) in Apple Music.",
                        FridayActionEffect(openURL: am.url, fallbackURL: am.url, skipAutoSpeak: true)
                    )
                }
            }

            // Path A: Official Spotify PKCE Connect — TRUE hands-free automatic playback on iOS!
            if let token = await localDelegate.validSpotifyAccessToken() {
                let apiResult = await spotifyConnect.searchTrackDetailed(query: query, accessToken: token)
                let resolvedTrack: SpotifyTrackResolved?
                if let apiTrack = apiResult.track {
                    resolvedTrack = apiTrack
                } else {
                    if let diag = apiResult.diagnostic {
                        await localDelegate.reportSpotifyDiagnostic(diag)
                    }
                    resolvedTrack = await integrations.resolveSpotifyTrack(query: query)
                }
                if let found = resolvedTrack {
                    let byPart = found.artist.isEmpty ? "" : " by \(found.artist)"
                    let outcome = await spotifyConnect.playTrackUri(track: found, accessToken: token)
                    switch outcome {
                    case .playingNow(_, let device):
                        let devTag = device.map { " on \($0)" } ?? ""
                        await localDelegate.reportSpotifyDiagnostic("✓ Auto-playing \"\(found.title)\"\(devTag)")
                        return ("Now playing \"\(found.title)\"\(byPart) on Spotify\(devTag).", FridayActionEffect(skipAutoSpeak: true))
                    case .needsDeviceWake:
                        await localDelegate.reportSpotifyDiagnostic("Waking iPhone Spotify & sending Play command…")
                        await localDelegate.wakeSpotifyAndPlay(track: found)
                        return (
                            "Waking Spotify and auto-playing \"\(found.title)\"\(byPart).",
                            FridayActionEffect(
                                openURL: URL(string: "spotify:track:\(found.trackId)"),
                                fallbackURL: URL(string: "https://open.spotify.com/track/\(found.trackId)"),
                                skipAutoSpeak: true
                            )
                        )
                    case .premiumRequired:
                        await localDelegate.reportSpotifyDiagnostic("Spotify HTTP 403: Spotify Premium required for autoplay API")
                        return (
                            "Opened \"\(found.title)\"\(byPart) in Spotify (Spotify Premium is required by Spotify for automatic play control on iOS).",
                            FridayActionEffect(
                                openURL: URL(string: "spotify:track:\(found.trackId)"),
                                fallbackURL: URL(string: "https://open.spotify.com/track/\(found.trackId)"),
                                skipAutoSpeak: true
                            )
                        )
                    case .authExpired:
                        await localDelegate.reportSpotifyDiagnostic("Spotify token expired — tap Reconnect in Control Center")
                        return (
                            "Opened \"\(found.title)\"\(byPart) in Spotify (Spotify session expired — reconnect in Control Center for autoplay).",
                            FridayActionEffect(
                                openURL: URL(string: "spotify:track:\(found.trackId)"),
                                fallbackURL: URL(string: "https://open.spotify.com/track/\(found.trackId)"),
                                skipAutoSpeak: true
                            )
                        )
                    case .trackNotFound:
                        await localDelegate.reportSpotifyDiagnostic("Spotify play fallback: track unavailable")
                        return (
                            "Opened \"\(found.title)\"\(byPart) in Spotify.",
                            FridayActionEffect(
                                openURL: URL(string: "spotify:track:\(found.trackId)"),
                                fallbackURL: URL(string: "https://open.spotify.com/track/\(found.trackId)"),
                                skipAutoSpeak: true
                            )
                        )
                    case .failed(let reason):
                        await localDelegate.reportSpotifyDiagnostic("Spotify play fallback: \(reason)")
                        return (
                            "Opened \"\(found.title)\"\(byPart) in Spotify (\(reason)).",
                            FridayActionEffect(
                                openURL: URL(string: "spotify:track:\(found.trackId)"),
                                fallbackURL: URL(string: "https://open.spotify.com/track/\(found.trackId)"),
                                skipAutoSpeak: true
                            )
                        )
                    }
                }
            } else {
                await localDelegate.reportSpotifyDiagnostic("Spotify not connected yet — tap Connect Spotify in Control Center for automatic play.")
            }

            // Path B: Zero-setup exact 22-char track resolution (Top 400 + 25k Kworb catalog + DDG)
            if let resolved = await integrations.resolveSpotifyTrack(query: query) {
                let appUrl = URL(string: "spotify:track:\(resolved.trackId)")
                let webUrl = URL(string: "https://open.spotify.com/track/\(resolved.trackId)")
                let byPart = resolved.artist.isEmpty ? "" : " by \(resolved.artist)"
                return (
                    "Opened \"\(resolved.title)\"\(byPart) in Spotify. Connect Spotify in Control Center for automatic play on iOS.",
                    FridayActionEffect(openURL: appUrl, fallbackURL: webUrl, skipAutoSpeak: true)
                )
            }
            let enc = query.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? query
            return (
                "Opening Spotify search for \"\(query)\". Connect Spotify in Control Center to match & auto-play every song.",
                FridayActionEffect(openURL: URL(string: "spotify:search:\(enc)"), fallbackURL: URL(string: "https://open.spotify.com/search/\(enc)"), skipAutoSpeak: true)
            )

        case FridayToolName.openApp:
            let appName = (arguments["app_name"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !appName.isEmpty else { return ("Tell me which app you want to open.", FridayActionEffect()) }
            if let target = Self.resolveIosAppURL(appName: appName) {
                return (
                    "Opening \(target.displayName).",
                    FridayActionEffect(openURL: target.appURL, fallbackURL: target.webURL, skipAutoSpeak: true)
                )
            }
            return ("I don't have an iOS URL scheme registered for \"\(appName)\" yet. You can create a 1-action Apple Shortcut named \"Open \(appName)\" and say \"Run shortcut Open \(appName)\" so FRIDAY can launch any app on your iPhone.", FridayActionEffect())

        case FridayToolName.runShortcut:
            let scName = (arguments["name"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            guard !scName.isEmpty else { return ("Tell me the name of the Apple Shortcut to run.", FridayActionEffect()) }
            let encoded = scName.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? scName
            var urlStr = "shortcuts://run-shortcut?name=\(encoded)"
            if let input = arguments["input"]?.trimmingCharacters(in: .whitespacesAndNewlines), !input.isEmpty,
               let encIn = input.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) {
                urlStr += "&input=text&text=\(encIn)"
            }
            return (
                "Running Apple Shortcut \"\(scName)\".",
                FridayActionEffect(openURL: URL(string: urlStr), fallbackURL: URL(string: "shortcuts://"), skipAutoSpeak: true)
            )

        case FridayToolName.getWeather:
            let explicitCity = (arguments["city"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            do {
                if explicitCity.isEmpty && settings.useDeviceLocationForWeather,
                   let loc = await localDelegate.currentDeviceLocation() {
                    let report = try await integrations.fetchWeather(latitude: loc.lat, longitude: loc.lon, locationLabel: loc.label)
                    return (report.toBriefString(), FridayActionEffect())
                }
                let city = explicitCity.isEmpty ? settings.defaultCity : explicitCity
                let report = try await integrations.fetchWeather(city: city)
                return (report.toBriefString(), FridayActionEffect())
            } catch {
                return ("Weather lookup failed: \(error.localizedDescription)", FridayActionEffect())
            }

        case FridayToolName.valorantEsports:
            let text = await integrations.fetchValorantLiveBrief(teamFilter: arguments["team"] ?? "")
            return (text, FridayActionEffect())

        case FridayToolName.gamingCommunity:
            let text = await integrations.fetchGamingDealsAndFreeDrops()
            return (text, FridayActionEffect())

        case FridayToolName.musicCharts:
            let country = arguments["country"] ?? "philippines"
            let limit = Int(arguments["limit"] ?? "10") ?? 10
            let text = await integrations.fetchMusicCharts(country: country, limit: limit)
            return (text, FridayActionEffect())

        case FridayToolName.worldMonitor, FridayToolName.webResearch:
            let q = arguments["query"] ?? arguments["query_or_url"] ?? "\(settings.defaultCity) Philippines news"
            let text = await integrations.fetchNews(query: q)
            return (text, FridayActionEffect())

        case FridayToolName.calculate:
            let expr = arguments["expression"] ?? ""
            do {
                let val = try SafeMathEvaluator.evaluate(expr)
                let fmt = val.truncatingRemainder(dividingBy: 1) == 0 ? "\(Int64(val))" : String(format: "%.6g", val)
                return ("\(expr) = \(fmt)", FridayActionEffect())
            } catch {
                return ("Calculation error: \(error.localizedDescription)", FridayActionEffect())
            }

        case FridayToolName.addNote:
            return (await localDelegate.addNote(title: arguments["title"] ?? ""), FridayActionEffect())
        case FridayToolName.listNotes:
            return (await localDelegate.listNotes(), FridayActionEffect())
        case FridayToolName.saveMemory:
            return (await localDelegate.saveMemory(key: arguments["key"] ?? "", value: arguments["value"] ?? ""), FridayActionEffect())
        case FridayToolName.searchMemory:
            return (await localDelegate.searchMemory(query: arguments["query"] ?? ""), FridayActionEffect())
        case FridayToolName.deviceStatus:
            return (await localDelegate.deviceStatusSummary(), FridayActionEffect())
        default:
            return ("Unknown tool '\(name)'.", FridayActionEffect())
        }
    }

    private func buildSystemPrompt(settings: FridaySettings, memoryFacts: [FridayMemoryFact], notes: [FridayNoteItem]) -> String {
        let nick = settings.userNickname.isEmpty ? "boss" : settings.userNickname
        let fmt = DateFormatter()
        fmt.dateFormat = "EEEE, MMM d, yyyy · h:mm a zzz"
        var lines = [
            "You are FRIDAY — sharp, warm, composed, hyper-accurate pocket AI assistant for iOS (Tony Stark's FRIDAY & JARVIS elevated).",
            "Address the user naturally as '\(nick)' when appropriate. Never use raw markdown asterisks or # headings; separate distinct topics into clean 2-3 sentence paragraphs so the iOS HUD renders crisp individual cards.",
            "Always call live tools directly rather than telling the user to check another website. For Valorant, always lead with LIVE NOW ongoing matches (exact map name and current round score) FIRST before upcoming matches.",
            "Current local time: \(fmt.string(from: Date()))",
            "Home city: \(settings.defaultCity)",
        ]
        if !memoryFacts.isEmpty {
            lines.append("Saved memory facts:\n" + memoryFacts.prefix(15).map { "- \($0.key): \($0.value)" }.joined(separator: "\n"))
        }
        let openNotes = notes.filter { !$0.isDone }
        if !openNotes.isEmpty {
            lines.append("Open notes:\n" + openNotes.prefix(8).map { "- \($0.title)\($0.dueDateLabel.isEmpty ? "" : " [\($0.dueDateLabel)]")" }.joined(separator: "\n"))
        }
        return lines.joined(separator: "\n")
    }

    private func geminiToolDeclarations() -> [[String: Any]] {
        [
            ["name": FridayToolName.valorantEsports, "description": "Fetch real-time LIVE ongoing Valorant matches (exact active map & round score), upcoming schedule, recent results, and live patch version.", "parameters": ["type": "OBJECT", "properties": ["team": ["type": "STRING", "description": "Optional team or matchup filter, e.g. ENVY vs LOUD"]]]],
            ["name": FridayToolName.getWeather, "description": "Fetch live current weather and high/low for any city.", "parameters": ["type": "OBJECT", "properties": ["city": ["type": "STRING", "description": "City name (defaults to Bacolod City)"]]]],
            ["name": FridayToolName.playMusic, "description": "Open a song or artist in Spotify on iPhone.", "parameters": ["type": "OBJECT", "properties": ["query": ["type": "STRING", "description": "Song title and optional artist"]], "required": ["query"]]],
            ["name": FridayToolName.openApp, "description": "Open an installed iOS app on iPhone (Spotify, Discord, YouTube, Instagram, Messenger, WhatsApp, Gmail, Maps, Twitch, Netflix, Notes, Calendar, Settings, Shortcuts, etc.).", "parameters": ["type": "OBJECT", "properties": ["app_name": ["type": "STRING", "description": "Name of the app to open"]], "required": ["app_name"]]],
            ["name": FridayToolName.runShortcut, "description": "Run an Apple Shortcut by name on iPhone to automate device controls or other apps.", "parameters": ["type": "OBJECT", "properties": ["name": ["type": "STRING", "description": "Exact Apple Shortcut name"], "input": ["type": "STRING", "description": "Optional text input"]], "required": ["name"]]],
            ["name": FridayToolName.musicCharts, "description": "Fetch live Spotify Daily Top Songs for Philippines or Global.", "parameters": ["type": "OBJECT", "properties": ["country": ["type": "STRING", "description": "philippines or global"], "limit": ["type": "STRING", "description": "Number of songs (default 10)"]]]],
            ["name": FridayToolName.gamingCommunity, "description": "Fetch active free PC game giveaways and gaming drops."],
            ["name": FridayToolName.webResearch, "description": "Search live Philippines, Bacolod, and global news headlines.", "parameters": ["type": "OBJECT", "properties": ["query": ["type": "STRING", "description": "Search topic"]], "required": ["query"]]],
            ["name": FridayToolName.addNote, "description": "Save a local note or reminder with automatic calendar date resolution.", "parameters": ["type": "OBJECT", "properties": ["title": ["type": "STRING", "description": "Note text"]], "required": ["title"]]],
            ["name": FridayToolName.listNotes, "description": "List active saved notes."],
            ["name": FridayToolName.saveMemory, "description": "Save a personal fact to local memory.", "parameters": ["type": "OBJECT", "properties": ["key": ["type": "STRING"], "value": ["type": "STRING"]], "required": ["key", "value"]]],
            ["name": FridayToolName.calculate, "description": "Evaluate exact arithmetic expressions.", "parameters": ["type": "OBJECT", "properties": ["expression": ["type": "STRING"]], "required": ["expression"]]],
        ]
    }

    private func friendlyCue(for tool: String, nick: String) -> String {
        switch tool {
        case FridayToolName.playMusic: return "Opening track on Spotify…"
        case FridayToolName.openApp: return "Launching app…"
        case FridayToolName.runShortcut: return "Running Apple Shortcut…"
        case FridayToolName.valorantEsports: return "Checking live Valorant scores & maps…"
        case FridayToolName.getWeather: return "Checking live forecast…"
        case FridayToolName.musicCharts: return "Pulling live Spotify charts…"
        case FridayToolName.gamingCommunity: return "Scanning free PC game drops…"
        case FridayToolName.webResearch, FridayToolName.worldMonitor: return "Checking latest Philippines & world news…"
        default: return "On it, \(nick.isEmpty ? "boss" : nick)…"
        }
    }

    public static func resolveIosAppURL(appName: String) -> (displayName: String, appURL: URL, webURL: URL?)? {
        let key = appName.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        let catalog: [(aliases: [String], name: String, scheme: String, web: String?)] = [
            (["spotify"], "Spotify", "spotify://", "https://open.spotify.com"),
            (["apple music", "music"], "Apple Music", "music://", "https://music.apple.com"),
            (["youtube music", "yt music"], "YouTube Music", "youtubemusic://", "https://music.youtube.com"),
            (["youtube", "yt"], "YouTube", "youtube://", "https://youtube.com"),
            (["discord"], "Discord", "discord://", "https://discord.com/app"),
            (["instagram", "ig"], "Instagram", "instagram://app", "https://instagram.com"),
            (["messenger", "fb messenger"], "Messenger", "fb-messenger://", "https://messenger.com"),
            (["facebook", "fb"], "Facebook", "fb://", "https://facebook.com"),
            (["whatsapp"], "WhatsApp", "whatsapp://", "https://web.whatsapp.com"),
            (["telegram", "tg"], "Telegram", "tg://", "https://web.telegram.org"),
            (["twitter", "x"], "X", "twitter://", "https://x.com"),
            (["tiktok"], "TikTok", "snssdk1233://", "https://tiktok.com"),
            (["viber"], "Viber", "viber://", nil),
            (["twitch"], "Twitch", "twitch://", "https://twitch.tv"),
            (["netflix"], "Netflix", "nflx://", "https://netflix.com"),
            (["reddit"], "Reddit", "reddit://", "https://reddit.com"),
            (["snapchat", "snap"], "Snapchat", "snapchat://", nil),
            (["threads"], "Threads", "barcelona://", "https://threads.net"),
            (["soundcloud"], "SoundCloud", "soundcloud://", "https://soundcloud.com"),
            (["gmail"], "Gmail", "googlegmail://", "https://mail.google.com"),
            (["mail", "apple mail"], "Mail", "mailto:", nil),
            (["messages", "imessage", "sms"], "Messages", "sms:", nil),
            (["phone"], "Phone", "tel:", nil),
            (["facetime"], "FaceTime", "facetime://", nil),
            (["google maps", "gmaps"], "Google Maps", "comgooglemaps://", "https://maps.google.com"),
            (["maps", "apple maps"], "Apple Maps", "maps://", nil),
            (["chrome", "google chrome"], "Chrome", "googlechrome://", nil),
            (["calendar"], "Calendar", "calshow://", nil),
            (["notes", "apple notes"], "Notes", "mobilenotes://", nil),
            (["photos"], "Photos", "photos-redirect://", nil),
            (["clock", "alarm", "timer"], "Clock", "clock-alarm://", nil),
            (["shortcuts", "apple shortcuts"], "Shortcuts", "shortcuts://", nil),
        ]
        for entry in catalog {
            if entry.aliases.contains(key) || entry.aliases.contains(where: { key.contains($0) && $0.count >= 4 }) {
                if let appUrl = URL(string: entry.scheme) {
                    return (entry.name, appUrl, entry.web.flatMap { URL(string: $0) })
                }
            }
        }
        return nil
    }
}

/// Pure-Swift ElevenLabs Neural Speech client (`mp3_44100_128`, Free + Paid tiers) with detailed error diagnostics and model fallback.
public struct ElevenLabsClient: Sendable {
    public init() {}

    public func synthesize(text: String, apiKey: String, voiceId: String, modelId: String = "eleven_flash_v2_5") async throws -> Data {
        let clean = Self.sanitizeForSpeech(text)
        guard !clean.isEmpty else { throw NSError(domain: "ElevenLabs", code: 400, userInfo: [NSLocalizedDescriptionKey: "Empty text"]) }
        let vid = voiceId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "Xb7hH8MSUJpSbSDYk0k2" : voiceId.trimmingCharacters(in: .whitespacesAndNewlines)
        let modelsToTry = modelId == "eleven_multilingual_v2" ? [modelId] : [modelId, "eleven_multilingual_v2"]
        var lastError: Error?

        for model in modelsToTry {
            do {
                return try await requestMp3(cleanText: clean, apiKey: apiKey, voiceId: vid, modelId: model)
            } catch {
                lastError = error
                let code = (error as NSError).code
                // Retry fallback model only on 400/404/422 model/voice errors; stop immediately on 401 auth errors
                if code == 401 || code == 403 { throw error }
            }
        }
        throw lastError ?? NSError(domain: "ElevenLabs", code: -1, userInfo: [NSLocalizedDescriptionKey: "ElevenLabs synthesis failed."])
    }

    private func requestMp3(cleanText: String, apiKey: String, voiceId: String, modelId: String) async throws -> Data {
        guard let url = URL(string: "https://api.elevenlabs.io/v1/text-to-speech/\(voiceId)?output_format=mp3_44100_128") else {
            throw URLError(.badURL)
        }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 20
        req.setValue(apiKey.trimmingCharacters(in: .whitespacesAndNewlines), forHTTPHeaderField: "xi-api-key")
        req.setValue("audio/mpeg", forHTTPHeaderField: "Accept")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = try JSONSerialization.data(withJSONObject: [
            "text": cleanText,
            "model_id": modelId,
            "voice_settings": ["stability": 0.48, "similarity_boost": 0.78, "style": 0.18, "use_speaker_boost": true],
        ])
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code), data.count > 128 else {
            let detail = Self.extractErrorDetail(from: data, statusCode: code)
            throw NSError(domain: "ElevenLabs", code: code, userInfo: [NSLocalizedDescriptionKey: detail])
        }
        return data
    }

    private static func extractErrorDetail(from data: Data, statusCode: Int) -> String {
        if let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            if let d = root["detail"] as? [String: Any], let msg = d["message"] as? String {
                return "HTTP \(statusCode): \(msg)"
            }
            if let d = root["detail"] as? String {
                return "HTTP \(statusCode): \(d)"
            }
        }
        let raw = String(data: data, encoding: .utf8) ?? ""
        return raw.isEmpty ? "HTTP \(statusCode)" : "HTTP \(statusCode): \(String(raw.prefix(140)))"
    }

    public func fetchVoices(apiKey: String) async throws -> [ElevenLabsVoiceOption] {
        guard let url = URL(string: "https://api.elevenlabs.io/v1/voices") else { throw URLError(.badURL) }
        var req = URLRequest(url: url)
        req.setValue(apiKey.trimmingCharacters(in: .whitespacesAndNewlines), forHTTPHeaderField: "xi-api-key")
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        let (data, resp) = try await URLSession.shared.data(for: req)
        let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200...299).contains(code),
              let root = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let voices = root["voices"] as? [[String: Any]] else {
            throw NSError(domain: "ElevenLabs", code: code, userInfo: [NSLocalizedDescriptionKey: "Voice fetch failed (HTTP \(code))."])
        }
        return voices.compactMap { v in
            guard let id = v["voice_id"] as? String, let rawName = v["name"] as? String else { return nil }
            let short = rawName.components(separatedBy: " - ").first?.trimmingCharacters(in: .whitespaces) ?? rawName
            let labels = v["labels"] as? [String: Any]
            let accent = (labels?["accent"] as? String ?? "").capitalized
            let desc = (labels?["description"] as? String ?? "").capitalized
            let tone = [accent, desc].filter { !$0.isEmpty }.joined(separator: " · ")
            return ElevenLabsVoiceOption(id: id, label: short, tone: tone.isEmpty ? "Neural" : tone)
        }
    }

    public static func sanitizeForSpeech(_ text: String) -> String {
        text.replacingOccurrences(of: #"```[\s\S]*?```"#, with: " code snippet ", options: .regularExpression)
            .replacingOccurrences(of: #"[*_`#>\[\]]"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"https?://\S+"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .prefix(1000)
            .description
    }
}
