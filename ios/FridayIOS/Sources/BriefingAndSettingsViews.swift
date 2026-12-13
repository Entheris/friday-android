import SwiftUI
import FridayCore

struct BriefingSheetView: View {
    @ObservedObject var vm: FridayViewModel
    @Environment(\.dismiss) private var dismiss

    private var palette: FridayPalette {
        FridayPalette.forPreset(vm.settings.themePreset)
    }

    var body: some View {
        NavigationStack {
            ZStack {
                LinearGradient(colors: [palette.backgroundTop, palette.backgroundBottom], startPoint: .top, endPoint: .bottom)
                    .ignoresSafeArea()

                ScrollView(showsIndicators: false) {
                    VStack(spacing: 14) {
                        if vm.isLoadingBriefing {
                            ProgressView("Refreshing live feeds…")
                                .tint(palette.primary)
                                .foregroundColor(palette.textMuted)
                                .padding(.vertical, 20)
                        }

                        if let w = vm.weather {
                            briefingCard(
                                title: "Live Weather · \(w.locationLabel)",
                                body: w.toBriefString(),
                                footer: "Open-Meteo · Live"
                            )
                        }

                        if !vm.briefingValorant.isEmpty {
                            briefingCard(
                                title: "Valorant Live Matches & Patch",
                                body: vm.briefingValorant,
                                footer: "VLR.gg · Riot"
                            )
                        }

                        if !vm.briefingNews.isEmpty {
                            briefingCard(
                                title: "Philippines & Local Headlines",
                                body: vm.briefingNews,
                                footer: "Google News PH"
                            )
                        }

                        if !vm.briefingGaming.isEmpty {
                            briefingCard(
                                title: "Active Free PC Game Drops",
                                body: vm.briefingGaming,
                                footer: "GamerPower"
                            )
                        }
                    }
                    .padding(16)
                }
            }
            .navigationTitle("Live Briefing")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .navigationBarLeading) {
                    Button {
                        vm.refreshBriefing()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    private func briefingCard(title: String, body: String, footer: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title)
                .font(.system(size: 14, weight: .bold, design: .rounded))
                .foregroundColor(palette.primary)
            Text(body)
                .font(.system(size: 13.5, design: .rounded))
                .foregroundColor(palette.textPrimary)
                .fixedSize(horizontal: false, vertical: true)
            Text(footer)
                .font(.system(size: 10, weight: .medium, design: .monospaced))
                .foregroundColor(palette.textMuted.opacity(0.75))
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(15)
        .background(palette.surfaceCard)
        .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.surfaceBorder, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 18))
    }
}

struct ControlCenterSheetView: View {
    @ObservedObject var vm: FridayViewModel
    @ObservedObject var voice: VoiceAndWakeManager
    @ObservedObject var location: LocationWeatherManager
    @Environment(\.dismiss) private var dismiss

    @State private var geminiKeyInput = ""
    @State private var openAiKeyInput = ""
    @State private var elevenKeyInput = ""
    @State private var spotifyClientIdInput = ""
    @State private var saveFeedback = ""

    private func flushPendingKeys() {
        if !geminiKeyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            saveFeedback = "Gemini: " + vm.saveSecret(geminiKeyInput, for: .geminiApiKey)
            geminiKeyInput = ""
        }
        if !openAiKeyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            saveFeedback = "OpenAI: " + vm.saveSecret(openAiKeyInput, for: .openAiApiKey)
            openAiKeyInput = ""
        }
        if !elevenKeyInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            saveFeedback = "ElevenLabs: " + vm.saveSecret(elevenKeyInput, for: .elevenLabsApiKey)
            elevenKeyInput = ""
        }
        if !spotifyClientIdInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            saveFeedback = "Spotify Client ID: " + vm.saveSecret(spotifyClientIdInput, for: .spotifyClientId)
            spotifyClientIdInput = ""
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Profile & Location Weather") {
                    TextField("Nickname", text: Binding(
                        get: { vm.settings.userNickname },
                        set: { val in vm.updateSettings { $0.userNickname = val } }
                    ))
                    Toggle("Use Current Location for Weather", isOn: Binding(
                        get: { vm.settings.useDeviceLocationForWeather },
                        set: { val in vm.updateSettings { $0.useDeviceLocationForWeather = val } }
                    ))
                    if vm.settings.useDeviceLocationForWeather {
                        Text(location.statusLabel)
                            .font(.caption)
                            .foregroundColor(location.isAuthorized ? .green : .secondary)
                    }
                    TextField("Fallback / Default City", text: Binding(
                        get: { vm.settings.defaultCity },
                        set: { val in vm.updateSettings { $0.defaultCity = val } }
                    ))
                }

                Section("Visual Theme") {
                    Picker("HUD Theme", selection: Binding(
                        get: { vm.settings.themePreset },
                        set: { val in vm.updateSettings { $0.themePreset = val } }
                    )) {
                        ForEach(FridayThemePreset.allCases) { preset in
                            Text(preset.label).tag(preset)
                        }
                    }
                }

                Section("AI Engine (Encrypted On-Device Vault)") {
                    Picker("Provider", selection: Binding(
                        get: { vm.settings.provider },
                        set: { val in vm.updateSettings { $0.provider = val } }
                    )) {
                        ForEach(FridayAiProvider.allCases) { p in
                            Text(p.label).tag(p)
                        }
                    }

                    if vm.settings.provider == .gemini {
                        let modelChoices: [String] = vm.geminiModels.contains(vm.settings.geminiModel)
                            ? vm.geminiModels
                            : ([vm.settings.geminiModel] + vm.geminiModels)
                        Picker("Gemini Model", selection: Binding(
                            get: { vm.settings.geminiModel },
                            set: { val in vm.updateSettings { $0.geminiModel = val } }
                        )) {
                            ForEach(modelChoices, id: \.self) { m in
                                Text(m).tag(m)
                            }
                        }
                        HStack {
                            Text("Gemini Key Status")
                            Spacer()
                            Text(vm.hasSecret(.geminiApiKey) ? "✓ Active" : "Not set")
                                .font(.caption.bold())
                                .foregroundColor(vm.hasSecret(.geminiApiKey) ? .green : .orange)
                        }
                        SecureField(
                            vm.hasSecret(.geminiApiKey) ? "Paste new Gemini key to replace" : "Paste Gemini AI Studio Key",
                            text: $geminiKeyInput
                        )
                        Button("Save Gemini Key") {
                            flushPendingKeys()
                        }
                        .disabled(geminiKeyInput.trimmingCharacters(in: .whitespaces).isEmpty)
                        Button("Load Models From My Gemini Key") {
                            flushPendingKeys()
                            vm.fetchGeminiModels()
                        }
                        if !vm.geminiModelStatusMessage.isEmpty {
                            Text(vm.geminiModelStatusMessage)
                                .font(.caption)
                                .foregroundColor(vm.geminiModelStatusMessage.hasPrefix("✓") ? .green : .secondary)
                        }
                    } else if vm.settings.provider == .openAiCompatible {
                        TextField("Base URL", text: Binding(
                            get: { vm.settings.openAiBaseUrl },
                            set: { val in vm.updateSettings { $0.openAiBaseUrl = val } }
                        ))
                        TextField("Model", text: Binding(
                            get: { vm.settings.openAiModel },
                            set: { val in vm.updateSettings { $0.openAiModel = val } }
                        ))
                        SecureField(
                            vm.hasSecret(.openAiApiKey) ? "OpenAI Key Saved (paste to replace)" : "Paste API Key",
                            text: $openAiKeyInput
                        )
                        Button("Save API Key") {
                            flushPendingKeys()
                        }
                        .disabled(openAiKeyInput.trimmingCharacters(in: .whitespaces).isEmpty)
                    }

                    if !saveFeedback.isEmpty {
                        Text(saveFeedback)
                            .font(.caption)
                            .foregroundColor(.green)
                    }
                }

                Section("Voice & Hands-Free Wake Word") {
                    Toggle("Auto-Speak Replies", isOn: Binding(
                        get: { vm.settings.autoSpeakReplies },
                        set: { val in vm.updateSettings { $0.autoSpeakReplies = val } }
                    ))
                    Toggle("Hands-Free \"Hey FRIDAY\" (Foreground)", isOn: Binding(
                        get: { vm.settings.wakeWordEnabled },
                        set: { val in vm.updateSettings { $0.wakeWordEnabled = val } }
                    ))
                    Picker("Voice Recognition Accent", selection: Binding(
                        get: { vm.settings.speechLocale },
                        set: { val in vm.updateSettings { $0.speechLocale = val } }
                    )) {
                        Text("English (Philippines · Taglish)").tag("en-PH")
                        Text("English (US)").tag("en-US")
                        Text("Filipino / Tagalog").tag("fil-PH")
                        Text("English (UK)").tag("en-GB")
                        Text("iPhone Default").tag("auto")
                    }
                    Picker("Voice Engine", selection: Binding(
                        get: { vm.settings.voiceEngine },
                        set: { val in vm.updateSettings { $0.voiceEngine = val } }
                    )) {
                        ForEach(FridayVoiceEngine.allCases) { eng in
                            Text(eng.label).tag(eng)
                        }
                    }

                    if vm.settings.voiceEngine == .elevenLabs {
                        HStack {
                            Text("ElevenLabs Key Status")
                            Spacer()
                            Text(vm.hasSecret(.elevenLabsApiKey) ? "✓ Active" : "Not set")
                                .font(.caption.bold())
                                .foregroundColor(vm.hasSecret(.elevenLabsApiKey) ? .green : .orange)
                        }
                        SecureField(
                            vm.hasSecret(.elevenLabsApiKey) ? "Paste new ElevenLabs key to replace" : "Paste ElevenLabs Key",
                            text: $elevenKeyInput
                        )
                        Button("Save ElevenLabs Key") {
                            flushPendingKeys()
                        }
                        .disabled(elevenKeyInput.trimmingCharacters(in: .whitespaces).isEmpty)

                        Picker("Voice", selection: Binding(
                            get: { vm.settings.elevenLabsVoiceId },
                            set: { newId in
                                let name = vm.elevenLabsVoices.first(where: { $0.id == newId })?.label ?? "Voice"
                                vm.updateSettings {
                                    $0.elevenLabsVoiceId = newId
                                    $0.elevenLabsVoiceName = name
                                }
                            }
                        )) {
                            ForEach(vm.elevenLabsVoices) { voice in
                                Text("\(voice.label) · \(voice.tone)").tag(voice.id)
                            }
                        }

                        Button("Load Voices From My ElevenLabs Account") {
                            flushPendingKeys()
                            vm.fetchElevenLabsVoices()
                        }

                        if !vm.voiceStatusMessage.isEmpty {
                            Text(vm.voiceStatusMessage)
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                    }

                    Button("Test Voice Output") {
                        flushPendingKeys()
                        vm.previewVoice(allowFallback: false)
                    }

                    if !voice.lastVoiceDiagnostics.isEmpty {
                        Text(voice.lastVoiceDiagnostics)
                            .font(.caption)
                            .foregroundColor(voice.lastVoiceDiagnostics.contains("failed") || voice.lastVoiceDiagnostics.contains("error") ? .red : .cyan)
                    }
                }

                Section("Spotify Automatic Playback (iOS)") {
                    HStack {
                        Text("Spotify Connect")
                        Spacer()
                        Text(vm.isSpotifyConnected ? "✓ Autoplay Active" : "Not linked")
                            .font(.caption.bold())
                            .foregroundColor(vm.isSpotifyConnected ? .green : .secondary)
                    }
                    Text("Apple & Spotify block URL links from pressing Play automatically on iOS. Link your free Spotify Developer Client ID once (Redirect URI: friday://spotify-callback) so FRIDAY searches Spotify's full catalog and auto-plays tracks directly.")
                        .font(.caption)
                        .foregroundColor(.secondary)
                    TextField(
                        vm.savedSpotifyClientId.isEmpty ? "Paste Spotify Client ID" : "Client ID saved (paste to replace)",
                        text: $spotifyClientIdInput
                    )
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)

                    if vm.isSpotifyConnected {
                        Button("Test Autoplay (Isa Lang)") {
                            flushPendingKeys()
                            dismiss()
                            vm.testSpotifyAutoplay()
                        }
                        Button("Reconnect Spotify Account") {
                            let cid = spotifyClientIdInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                ? vm.savedSpotifyClientId
                                : spotifyClientIdInput
                            vm.connectSpotify(clientId: cid)
                        }
                        Button("Disconnect Spotify", role: .destructive) {
                            vm.disconnectSpotify()
                        }
                    } else {
                        Button("Connect Spotify Account (True Autoplay)") {
                            let cid = spotifyClientIdInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                                ? vm.savedSpotifyClientId
                                : spotifyClientIdInput
                            vm.connectSpotify(clientId: cid)
                        }
                        .disabled(spotifyClientIdInput.trimmingCharacters(in: .whitespaces).isEmpty && vm.savedSpotifyClientId.isEmpty)
                    }

                    if !vm.spotifyStatusMessage.isEmpty {
                        let diag = vm.spotifyStatusMessage
                        let isErr = diag.localizedCaseInsensitiveContains("failed")
                            || diag.localizedCaseInsensitiveContains("expired")
                            || diag.localizedCaseInsensitiveContains("HTTP 4")
                            || diag.localizedCaseInsensitiveContains("Premium")
                            || diag.localizedCaseInsensitiveContains("not connected")
                        Text(diag)
                            .font(.caption)
                            .foregroundColor(diag.hasPrefix("✓") ? .green : (isErr ? .red : .cyan))
                    }
                }

                Section("iPhone Permissions, Spotify & Apple Shortcuts") {
                    Text("iOS grants app access automatically via a one-time \"Open\" popup when FRIDAY launches Spotify, Discord, YouTube, Instagram, Maps, etc. For any extra iPhone automation, say \"Run shortcut <Name>\".")
                        .font(.caption)
                        .foregroundColor(.secondary)
                    Button("Open iPhone Settings → FRIDAY (Mic & Speech)") {
                        vm.openAppPermissionsSettings()
                    }
                    Button("Test Spotify Handoff (Approve 1-Time iOS Prompt)") {
                        vm.testOpenSpotify()
                    }
                }

                Section("Notes Vault (\(vm.notes.count))") {
                    if vm.notes.isEmpty {
                        Text("Say \"Add a note, meeting on Monday\" to auto-resolve calendar dates.")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(vm.notes) { note in
                            HStack {
                                Button {
                                    vm.toggleNoteDone(note)
                                } label: {
                                    Image(systemName: note.isDone ? "checkmark.circle.fill" : "circle")
                                        .foregroundColor(note.isDone ? .green : .secondary)
                                }
                                .buttonStyle(.plain)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(note.title)
                                        .strikethrough(note.isDone)
                                    if !note.dueDateLabel.isEmpty {
                                        Text(note.dueDateLabel)
                                            .font(.caption2)
                                            .foregroundColor(.cyan)
                                    }
                                }
                            }
                            .swipeActions {
                                Button(role: .destructive) { vm.deleteNote(note) } label: {
                                    Label("Delete", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                Section("Memory Vault (\(vm.memoryFacts.count))") {
                    if vm.memoryFacts.isEmpty {
                        Text("Say \"Remember that my favorite team is PRX\" to save local memory.")
                            .font(.caption)
                            .foregroundColor(.secondary)
                    } else {
                        ForEach(vm.memoryFacts) { fact in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(fact.key).font(.caption.bold())
                                Text(fact.value).font(.subheadline)
                            }
                            .swipeActions {
                                Button(role: .destructive) { vm.deleteMemory(fact) } label: {
                                    Label("Delete", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                Section("About FRIDAY iOS") {
                    LabeledContent("Version", value: "1.9.5-alpha.1")
                    LabeledContent("Minimum iOS", value: "iOS 16.0+")
                    LabeledContent("Privacy", value: "On-device vault · Zero embedded keys")
                }
            }
            .navigationTitle("Control Center")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        flushPendingKeys()
                        dismiss()
                    }
                }
            }
            .onDisappear {
                flushPendingKeys()
            }
        }
        .preferredColorScheme(.dark)
    }
}
