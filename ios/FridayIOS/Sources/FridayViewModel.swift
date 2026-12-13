import Foundation
import SwiftUI
import UIKit
import FridayCore

@MainActor
final class FridayViewModel: ObservableObject {
    @Published var settings: FridaySettings
    @Published var assistantState: FridayAssistantState = .idle
    @Published var statusLine: String = "Standing by"
    @Published var greetingLine: String = "Standing by, boss."
    @Published var activeSessionId: String
    @Published var sessions: [FridayChatSession]
    @Published var messages: [FridayChatMessage]
    @Published var memoryFacts: [FridayMemoryFact]
    @Published var notes: [FridayNoteItem]
    @Published var weather: WeatherSummary?
    @Published var briefingNews: String = ""
    @Published var briefingValorant: String = ""
    @Published var briefingGaming: String = ""
    @Published var isLoadingBriefing = false
    @Published var elevenLabsVoices: [ElevenLabsVoiceOption] = ElevenLabsVoiceOption.defaults
    @Published var geminiModels: [String] = FridayBrain.presetGeminiModels
    @Published var geminiModelStatusMessage: String = ""
    @Published var voiceStatusMessage: String = ""
    @Published var spotifyStatusMessage: String = ""

    let voice = VoiceAndWakeManager()
    let location = LocationWeatherManager()

    private let brain: FridayBrain
    private let integrations: FridayLiveIntegrations
    private let spotifyConnect = SpotifyConnectClient()
    private let spotifyAuth = SpotifyAuthSession()
    private let store = LocalPersistenceStore.shared
    private let vault = KeychainSecretVault.shared
    private let elevenLabs = ElevenLabsClient()
    private var snapshot: FridayLocalSnapshot
    private var spotifyWakeTask: Task<Void, Never>?
    private var spotifyBgTaskId: UIBackgroundTaskIdentifier = .invalid

    init() {
        let loaded = LocalPersistenceStore.shared.load()
        self.snapshot = loaded
        self.settings = loaded.settings
        self.memoryFacts = loaded.memoryFacts
        self.notes = loaded.notes

        let sid = loaded.activeSessionId.isEmpty ? "default" : loaded.activeSessionId
        self.activeSessionId = sid
        if loaded.sessions.isEmpty {
            let initial = FridayChatSession(id: sid, title: "New Conversation")
            self.sessions = [initial]
            self.snapshot.sessions = [initial]
        } else {
            self.sessions = loaded.sessions
        }
        self.messages = loaded.messagesBySession[sid] ?? []

        let live = FridayLiveIntegrations()
        self.integrations = live
        self.brain = FridayBrain(integrations: live)

        wireVoiceCallbacks()
        location.onAuthorizationGranted = { [weak self] in
            guard let self else { return }
            Task { await self.refreshWeatherAuto() }
        }
        Task { await bootstrap() }
    }

    private func wireVoiceCallbacks() {
        voice.onCommandCaptured = { [weak self] transcript in
            guard let self else { return }
            self.submitPrompt(transcript, fromVoice: true)
        }
        voice.onWakeTriggered = { [weak self] oneBreathCommand in
            guard let self else { return }
            if !oneBreathCommand.isEmpty {
                self.submitPrompt(oneBreathCommand, fromVoice: true)
            } else {
                self.assistantState = .listening
                self.statusLine = "Heard \"Hey FRIDAY\" · Speak now"
                self.voice.startActiveCommand(playWakeChime: false)
            }
        }
        voice.onSpeakingFinished = { [weak self] in
            guard let self else { return }
            if self.assistantState == .speaking || self.assistantState == .listening {
                self.assistantState = .idle
                self.statusLine = "Standing by"
            }
        }
    }

    private func bootstrap() async {
        voice.setSpeechLocale(settings.speechLocale)
        if settings.useDeviceLocationForWeather {
            location.requestPermissionIfNeeded()
        }
        // Pre-warm Spotify Top 400 charts and live location/default-city weather in parallel
        async let warmCharts: Void = integrations.warmSpotifyCharts()
        async let weatherFetch: WeatherSummary? = fetchWeatherAuto()
        let (_, w) = await (warmCharts, weatherFetch)
        let vocab = await integrations.cachedMusicVocabulary(limit: 140)
        voice.updateContextualVocabulary(vocab)
        await applyWeatherUpdate(w)
        if settings.wakeWordEnabled {
            voice.setWakeWordEnabled(true)
        }
    }

    func refreshWeatherAuto() async {
        let w = await fetchWeatherAuto()
        await applyWeatherUpdate(w)
    }

    private func fetchWeatherAuto() async -> WeatherSummary? {
        if settings.useDeviceLocationForWeather,
           let loc = await location.fetchCoarseLocation(reverseGeocodeFallback: { [integrations] lat, lon in
               await integrations.reverseGeocodeCity(latitude: lat, longitude: lon)
           }),
           let report = try? await integrations.fetchWeather(latitude: loc.lat, longitude: loc.lon, locationLabel: loc.label) {
            return report
        }
        return try? await integrations.fetchWeather(city: settings.defaultCity)
    }

    private func applyWeatherUpdate(_ w: WeatherSummary?) async {
        self.weather = w
        self.greetingLine = await brain.buildGreeting(
            settings: settings,
            weather: w,
            openNotesCount: notes.filter { !$0.isDone }.count
        )
    }

    // MARK: - Prompt Handling
    func submitPrompt(_ raw: String, fromVoice: Bool = false) {
        let prompt = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !prompt.isEmpty else { return }

        voice.stopSpeaking()
        voice.pauseWakeForBusyState()

        let userMsg = FridayChatMessage(
            sessionId: activeSessionId,
            role: .user,
            content: prompt,
            attachmentSummary: fromVoice ? "Voice" : nil
        )
        appendMessage(userMsg)
        assistantState = .thinking
        statusLine = "Processing…"

        let historySnapshot = messages
        let memSnapshot = memoryFacts
        let notesSnapshot = notes
        let currentSettings = settings
        let geminiKey = vault.get(.geminiApiKey)
        let openAiKey = vault.get(.openAiApiKey)
        let sid = activeSessionId

        Task {
            let response = await brain.handleTurn(
                prompt: prompt,
                sessionId: sid,
                history: historySnapshot,
                memoryFacts: memSnapshot,
                notes: notesSnapshot,
                settings: currentSettings,
                geminiApiKey: geminiKey,
                openAiApiKey: openAiKey,
                localDelegate: self,
                onStatus: { [weak self] cue in
                    await self?.setStatusLine(cue)
                }
            )

            self.appendMessage(response.message)
            self.assistantState = response.message.isError ? .error : .idle
            self.statusLine = response.message.isError ? "Check connection" : "Standing by"

            if let primary = response.effect.openURL {
                self.openExternalURL(primary, fallback: response.effect.fallbackURL)
            }

            if currentSettings.autoSpeakReplies && !response.effect.skipAutoSpeak && !response.message.isError {
                self.assistantState = .speaking
                self.voice.speak(
                    text: response.message.content,
                    settings: currentSettings,
                    elevenLabsKey: self.vault.get(.elevenLabsApiKey)
                )
            } else {
                self.voice.resumeWakeIfNeeded()
            }
        }
    }

    func setStatusLine(_ cue: String) {
        statusLine = cue
    }

    func toggleMic() {
        if voice.isListening {
            voice.toggleActiveListening()
            assistantState = .idle
            statusLine = "Standing by"
        } else {
            assistantState = .listening
            statusLine = "Listening · Speak freely"
            voice.toggleActiveListening()
        }
    }

    func stopSpeaking() {
        voice.stopSpeaking()
        if assistantState == .speaking {
            assistantState = .idle
            statusLine = "Standing by"
        }
        voice.resumeWakeIfNeeded()
    }

    // MARK: - Sessions & History
    func startNewSession() {
        let sid = UUID().uuidString
        let session = FridayChatSession(id: sid, title: "New Conversation")
        sessions.insert(session, at: 0)
        activeSessionId = sid
        messages = []
        persist()
    }

    func selectSession(_ session: FridayChatSession) {
        activeSessionId = session.id
        messages = snapshot.messagesBySession[session.id] ?? []
        persist()
    }

    func deleteSession(_ session: FridayChatSession) {
        sessions.removeAll { $0.id == session.id }
        snapshot.messagesBySession.removeValue(forKey: session.id)
        if activeSessionId == session.id {
            if let first = sessions.first {
                selectSession(first)
            } else {
                startNewSession()
            }
        } else {
            persist()
        }
    }

    // MARK: - Live Briefing Refresh
    func refreshBriefing() {
        isLoadingBriefing = true
        let city = weather?.locationLabel.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces)
            ?? settings.defaultCity
        Task {
            async let w: WeatherSummary? = fetchWeatherAuto()
            async let news = integrations.fetchNews(query: "\(city) news")
            async let val = integrations.fetchValorantLiveBrief()
            async let gaming = integrations.fetchGamingDealsAndFreeDrops()
            let (weatherRes, newsRes, valRes, gamingRes) = await (w, news, val, gaming)
            await self.applyWeatherUpdate(weatherRes)
            self.briefingNews = newsRes
            self.briefingValorant = valRes
            self.briefingGaming = gamingRes
            self.isLoadingBriefing = false
        }
    }

    // MARK: - Settings & Keychain Helpers
    func updateSettings(_ mutate: (inout FridaySettings) -> Void) {
        let oldWake = settings.wakeWordEnabled
        let oldLoc = settings.useDeviceLocationForWeather
        let oldCity = settings.defaultCity
        let oldLocale = settings.speechLocale
        mutate(&settings)
        if settings.speechLocale != oldLocale {
            voice.setSpeechLocale(settings.speechLocale)
        }
        if settings.wakeWordEnabled != oldWake {
            voice.setWakeWordEnabled(settings.wakeWordEnabled)
        }
        if settings.useDeviceLocationForWeather != oldLoc {
            if settings.useDeviceLocationForWeather {
                location.requestPermissionIfNeeded()
            }
            Task { await refreshWeatherAuto() }
        } else if settings.defaultCity != oldCity && (!settings.useDeviceLocationForWeather || !location.isAuthorized) {
            Task { await refreshWeatherAuto() }
        }
        persist()
    }

    @discardableResult
    func saveSecret(_ value: String, for key: FridaySecretKey) -> String {
        let msg = vault.set(value, for: key)
        objectWillChange.send()
        return msg
    }

    func hasSecret(_ key: FridaySecretKey) -> Bool {
        vault.hasKey(key)
    }

    func fetchGeminiModels() {
        guard let key = vault.get(.geminiApiKey), !key.isEmpty else {
            geminiModelStatusMessage = "Paste and save your Gemini API key first."
            return
        }
        geminiModelStatusMessage = "Loading live Gemini models…"
        Task {
            do {
                let list = try await brain.fetchAvailableGeminiModels(apiKey: key)
                if !list.isEmpty {
                    var merged = list
                    if !merged.contains(self.settings.geminiModel) && !self.settings.geminiModel.isEmpty {
                        // Prefer switching automatically if current model is missing from live list
                        let top = merged[0]
                        self.updateSettings { $0.geminiModel = top }
                        self.geminiModelStatusMessage = "✓ Loaded \(list.count) live models · Switched to \(top)."
                    } else {
                        self.geminiModelStatusMessage = "✓ Loaded \(list.count) live models from your Gemini key."
                    }
                    if !merged.contains(self.settings.geminiModel) {
                        merged.insert(self.settings.geminiModel, at: 0)
                    }
                    self.geminiModels = merged
                } else {
                    self.geminiModelStatusMessage = "No chat models returned for this key."
                }
            } catch {
                self.geminiModelStatusMessage = error.localizedDescription
            }
        }
    }

    func fetchElevenLabsVoices() {
        guard let key = vault.get(.elevenLabsApiKey), !key.isEmpty else {
            voiceStatusMessage = "Paste your ElevenLabs key first."
            return
        }
        voiceStatusMessage = "Loading voices…"
        Task {
            do {
                let list = try await elevenLabs.fetchVoices(apiKey: key)
                if !list.isEmpty {
                    self.elevenLabsVoices = list
                    self.voiceStatusMessage = "Loaded \(list.count) voices from your ElevenLabs account."
                }
            } catch {
                self.voiceStatusMessage = error.localizedDescription
            }
        }
    }

    func previewVoice(allowFallback: Bool = false) {
        voice.speak(
            text: "All systems online, \(settings.userNickname). FRIDAY iOS is ready whenever you need me.",
            settings: settings,
            elevenLabsKey: vault.get(.elevenLabsApiKey),
            allowFallbackToApple: allowFallback
        )
    }

    func openAppPermissionsSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url, options: [:], completionHandler: nil)
        }
    }

    var isSpotifyConnected: Bool {
        loadSpotifyTokens() != nil && hasSecret(.spotifyClientId)
    }

    var savedSpotifyClientId: String {
        vault.get(.spotifyClientId) ?? ""
    }

    func connectSpotify(clientId: String) {
        let cleanId = clientId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanId.isEmpty else {
            spotifyStatusMessage = "Paste your Spotify Developer Client ID first."
            return
        }
        vault.set(cleanId, for: .spotifyClientId)
        spotifyStatusMessage = "Opening Spotify sign-in…"
        Task {
            do {
                let (code, verifier) = try await spotifyAuth.authorize(clientId: cleanId)
                spotifyStatusMessage = "Completing Spotify PKCE link…"
                let tokens = try await spotifyConnect.exchangeCode(code: code, clientId: cleanId, codeVerifier: verifier)
                saveSpotifyTokens(tokens)
                spotifyStatusMessage = "✓ Spotify connected — hands-free automatic playback enabled."
                objectWillChange.send()
            } catch {
                spotifyStatusMessage = "Spotify link failed: \(error.localizedDescription)"
            }
        }
    }

    func disconnectSpotify() {
        vault.delete(.spotifyTokensJson)
        spotifyStatusMessage = "Spotify disconnected."
        objectWillChange.send()
    }

    private func loadSpotifyTokens() -> SpotifyTokens? {
        guard let raw = vault.get(.spotifyTokensJson),
              let data = raw.data(using: .utf8) else {
            return nil
        }
        return try? JSONDecoder().decode(SpotifyTokens.self, from: data)
    }

    private func saveSpotifyTokens(_ tokens: SpotifyTokens) {
        guard let data = try? JSONEncoder().encode(tokens),
              let str = String(data: data, encoding: .utf8) else {
            return
        }
        vault.set(str, for: .spotifyTokensJson)
    }

    func testOpenSpotify() {
        if let appUrl = URL(string: "spotify://") {
            openExternalURL(appUrl, fallback: URL(string: "https://open.spotify.com"))
        }
    }

    func testSpotifyAutoplay() {
        submitPrompt("Play Isa Lang by Arthur Nery on Spotify")
    }

    private func endSpotifyBackgroundTask() {
        if spotifyBgTaskId != .invalid {
            UIApplication.shared.endBackgroundTask(spotifyBgTaskId)
            spotifyBgTaskId = .invalid
        }
    }

    func toggleNoteDone(_ note: FridayNoteItem) {
        if let idx = notes.firstIndex(where: { $0.id == note.id }) {
            notes[idx].isDone.toggle()
            persist()
        }
    }

    func deleteNote(_ note: FridayNoteItem) {
        notes.removeAll { $0.id == note.id }
        persist()
    }

    func deleteMemory(_ fact: FridayMemoryFact) {
        memoryFacts.removeAll { $0.id == fact.id }
        persist()
    }

    // MARK: - Persistence & URL Launch
    private func appendMessage(_ msg: FridayChatMessage) {
        messages.append(msg)
        snapshot.messagesBySession[activeSessionId] = messages
        if let idx = sessions.firstIndex(where: { $0.id == activeSessionId }) {
            sessions[idx].messageCount = messages.count
            sessions[idx].updatedAtMs = msg.timestampMs
            if sessions[idx].title == "New Conversation" && msg.role == .user {
                sessions[idx].title = String(msg.content.prefix(42))
            }
        }
        persist()
    }

    private func persist() {
        snapshot.settings = settings
        snapshot.sessions = sessions
        snapshot.activeSessionId = activeSessionId
        snapshot.messagesBySession[activeSessionId] = messages
        snapshot.memoryFacts = memoryFacts
        snapshot.notes = notes
        store.save(snapshot)
    }

    private func openExternalURL(_ primary: URL, fallback: URL?) {
        if UIApplication.shared.canOpenURL(primary) {
            UIApplication.shared.open(primary, options: [:]) { success in
                if !success, let fallback {
                    UIApplication.shared.open(fallback, options: [:], completionHandler: nil)
                }
            }
        } else if let fallback {
            UIApplication.shared.open(fallback, options: [:], completionHandler: nil)
        } else {
            UIApplication.shared.open(primary, options: [:], completionHandler: nil)
        }
    }
}

// MARK: - Local Tool Delegate
extension FridayViewModel: FridayLocalToolDelegate {
    func saveMemory(key: String, value: String) async -> String {
        let cleanKey = key.trimmingCharacters(in: .whitespacesAndNewlines)
        let cleanVal = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanVal.isEmpty else { return "Nothing to remember." }
        if let idx = memoryFacts.firstIndex(where: { $0.key.lowercased() == cleanKey.lowercased() }) {
            memoryFacts[idx].value = cleanVal
            memoryFacts[idx].updatedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        } else {
            memoryFacts.insert(FridayMemoryFact(key: cleanKey.isEmpty ? "note" : cleanKey, value: cleanVal), at: 0)
        }
        persist()
        return "Got it — remembered \(cleanKey): \(cleanVal)."
    }

    func searchMemory(query: String) async -> String {
        guard !memoryFacts.isEmpty else { return "Your local memory vault is empty right now." }
        let q = query.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hits = q.isEmpty ? memoryFacts : memoryFacts.filter {
            $0.key.lowercased().contains(q) || $0.value.lowercased().contains(q)
        }
        guard !hits.isEmpty else { return "No saved memory matches '\(query)'." }
        return "Saved Memory:\n" + hits.prefix(10).map { "- \($0.key): \($0.value)" }.joined(separator: "\n")
    }

    func addNote(title: String) async -> String {
        let clean = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !clean.isEmpty else { return "Tell me what you want to note down." }
        let resolved = RelativeDateResolver.resolve(from: clean)
        let item = FridayNoteItem(
            title: clean,
            dueDateIso: resolved?.isoDate ?? "",
            dueDateLabel: resolved?.fullLabel ?? ""
        )
        notes.insert(item, at: 0)
        persist()
        if let date = resolved {
            return "Saved note: \"\(clean)\" — scheduled for \(date.fullLabel)."
        }
        return "Saved note: \"\(clean)\"."
    }

    func listNotes() async -> String {
        let open = notes.filter { !$0.isDone }
        guard !open.isEmpty else { return "You have no open notes right now." }
        return "Open Notes:\n" + open.prefix(12).map { n in
            n.dueDateLabel.isEmpty ? "- \(n.title)" : "- \(n.title) (\(n.dueDateLabel))"
        }.joined(separator: "\n")
    }

    func deviceStatusSummary() async -> String {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let level = UIDevice.current.batteryLevel
        let battery = level >= 0 ? "\(Int((level * 100).rounded()))%" : "N/A"
        let fmt = DateFormatter()
        fmt.dateFormat = "EEEE, MMM d, yyyy · h:mm a"
        return "Local time: \(fmt.string(from: Date())) · Device: \(UIDevice.current.model) (iOS \(UIDevice.current.systemVersion)) · Battery: \(battery)."
    }

    func currentDeviceLocation() async -> (lat: Double, lon: Double, label: String)? {
        guard settings.useDeviceLocationForWeather else { return nil }
        return await location.fetchCoarseLocation(reverseGeocodeFallback: { [integrations] lat, lon in
            await integrations.reverseGeocodeCity(latitude: lat, longitude: lon)
        })
    }

    func validSpotifyAccessToken() async -> String? {
        guard let clientId = vault.get(.spotifyClientId), !clientId.isEmpty,
              let tokens = loadSpotifyTokens() else {
            return nil
        }
        if !tokens.isExpiredOrExpiringSoon {
            return tokens.accessToken
        }
        guard !tokens.refreshToken.isEmpty else {
            spotifyStatusMessage = "Spotify session expired — tap Reconnect Spotify in Control Center."
            return nil
        }
        do {
            let refreshed = try await spotifyConnect.refreshTokens(clientId: clientId, refreshToken: tokens.refreshToken)
            saveSpotifyTokens(refreshed)
            return refreshed.accessToken
        } catch {
            spotifyStatusMessage = "Spotify token refresh failed: \(error.localizedDescription) — tap Reconnect."
            return nil
        }
    }

    func reportSpotifyDiagnostic(_ message: String) async {
        spotifyStatusMessage = message
    }

    func didAutoSelectGeminiModel(_ model: String) async {
        guard !model.isEmpty else { return }
        if !geminiModels.contains(model) {
            geminiModels.insert(model, at: 0)
        }
        updateSettings { $0.geminiModel = model }
        geminiModelStatusMessage = "✓ Auto-switched to active Gemini model: \(model)"
    }

    func wakeSpotifyAndPlay(track: SpotifyTrackResolved) async {
        // Request real iOS background execution time so iOS does not freeze FRIDAY
        // 100ms after opening `spotify:track:<id>`, letting PUT /v1/me/player/play fire once Spotify wakes!
        spotifyWakeTask?.cancel()
        endSpotifyBackgroundTask()
        spotifyBgTaskId = UIApplication.shared.beginBackgroundTask(withName: "FridaySpotifyAutoplay") { [weak self] in
            Task { @MainActor [weak self] in
                self?.spotifyWakeTask?.cancel()
                self?.endSpotifyBackgroundTask()
            }
        }
        spotifyWakeTask = Task { [weak self] in
            guard let self else { return }
            defer { self.endSpotifyBackgroundTask() }
            let delaysNs: [UInt64] = [
                800_000_000,
                1_000_000_000,
                1_300_000_000,
                1_600_000_000,
                2_000_000_000,
                2_500_000_000,
            ]
            for delayNs in delaysNs {
                if Task.isCancelled { return }
                try? await Task.sleep(nanoseconds: delayNs)
                if Task.isCancelled { return }
                guard let token = await self.validSpotifyAccessToken() else { return }
                let outcome = await self.spotifyConnect.playTrackUri(track: track, accessToken: token)
                switch outcome {
                case .playingNow(_, let dev):
                    let devTag = dev.map { " on \($0)" } ?? ""
                    self.spotifyStatusMessage = "✓ Auto-playing \"\(track.title)\"\(devTag)"
                    return
                case .premiumRequired:
                    self.spotifyStatusMessage = "Spotify HTTP 403: Spotify Premium is required for automatic play."
                    return
                case .authExpired:
                    self.spotifyStatusMessage = "Spotify session expired — tap Reconnect in Control Center."
                    return
                case .needsDeviceWake:
                    continue
                case .trackNotFound:
                    self.spotifyStatusMessage = "Spotify autoplay retry failed: track unavailable."
                    return
                case .failed(let reason):
                    self.spotifyStatusMessage = "Spotify autoplay retry failed: \(reason)"
                    return
                }
            }
            self.spotifyStatusMessage = "Opened \"\(track.title)\", but iPhone Spotify did not report an active Connect device yet."
        }
    }
}
