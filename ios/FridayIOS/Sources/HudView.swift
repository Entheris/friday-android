import SwiftUI
import FridayCore

struct HudView: View {
    @ObservedObject var vm: FridayViewModel
    @ObservedObject var voice: VoiceAndWakeManager
    @Binding var showBriefing: Bool
    @Binding var showSettings: Bool

    @State private var inputText = ""
    @State private var showHistorySheet = false
    @FocusState private var isComposerFocused: Bool

    private var palette: FridayPalette {
        FridayPalette.forPreset(vm.settings.themePreset)
    }

    private var liveState: FridayAssistantState {
        if voice.isListening { return .listening }
        if voice.isSpeaking { return .speaking }
        return vm.assistantState
    }

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [palette.backgroundTop, palette.backgroundBottom],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .ignoresSafeArea()

            VStack(spacing: 0) {
                topHudBar
                    .padding(.horizontal, 16)
                    .padding(.top, 8)

                if let banner = voice.permissionBanner {
                    Text(banner)
                        .font(.caption)
                        .foregroundColor(palette.danger)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 6)
                        .background(palette.danger.opacity(0.14))
                        .clipShape(Capsule())
                        .padding(.top, 6)
                }

                if vm.messages.isEmpty {
                    emptyHeroStage
                } else {
                    compactCoreHeader
                    conversationFeed
                }

                if voice.isListening {
                    liveListeningDock
                        .padding(.horizontal, 16)
                        .padding(.bottom, 10)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                } else {
                    composerBar
                        .padding(.horizontal, 14)
                        .padding(.bottom, 10)
                }
            }
        }
        .sheet(isPresented: $showHistorySheet) {
            ChatHistorySheet(vm: vm, palette: palette)
                .presentationDetents([.medium, .large])
                .presentationDragIndicator(.visible)
        }
    }

    // MARK: - Top Minimalist HUD Bar
    private var topHudBar: some View {
        HStack(spacing: 10) {
            Button {
                showHistorySheet = true
            } label: {
                HStack(spacing: 6) {
                    Circle()
                        .fill(voice.isListening ? palette.listenCyan : (voice.isWakeArmed ? palette.listenGreen : palette.primary))
                        .frame(width: 7, height: 7)
                    Text("FRIDAY")
                        .font(.system(size: 13, weight: .bold, design: .rounded))
                        .tracking(2.0)
                        .foregroundColor(palette.textPrimary)
                    Image(systemName: "chevron.down")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundColor(palette.textMuted)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(palette.surfaceCard)
                .overlay(Capsule().stroke(palette.surfaceBorder, lineWidth: 1))
                .clipShape(Capsule())
            }

            if let w = vm.weather {
                let displayCity = w.locationLabel.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces)
                    ?? vm.settings.defaultCity.components(separatedBy: ",").first ?? ""
                Text("\(Int(w.temperatureC.rounded()))° · \(displayCity)")
                    .font(.system(size: 11, weight: .medium, design: .rounded))
                    .foregroundColor(palette.textMuted)
                    .lineLimit(1)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(palette.surfaceCard.opacity(0.65))
                    .clipShape(Capsule())
            }

            Spacer()

            Button {
                vm.refreshBriefing()
                showBriefing = true
            } label: {
                Image(systemName: "sparkles.rectangle.stack")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(palette.secondary)
                    .frame(width: 34, height: 34)
                    .background(palette.surfaceCard)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.surfaceBorder, lineWidth: 1))
            }
            .accessibilityLabel("Live Briefing")

            Button {
                showSettings = true
            } label: {
                Image(systemName: "slider.horizontal.3")
                    .font(.system(size: 15, weight: .semibold))
                    .foregroundColor(palette.textPrimary)
                    .frame(width: 34, height: 34)
                    .background(palette.surfaceCard)
                    .clipShape(Circle())
                    .overlay(Circle().stroke(palette.surfaceBorder, lineWidth: 1))
            }
            .accessibilityLabel("Control Center")
        }
    }

    // MARK: - Empty Stage (Full Living Neural Core)
    private var emptyHeroStage: some View {
        ScrollView(showsIndicators: false) {
            VStack(spacing: 16) {
                Spacer(minLength: 26)
                LivingNeuralCoreView(
                    state: liveState,
                    amplitude: voice.amplitude,
                    palette: palette,
                    size: 215,
                    onTap: {
                        if voice.isSpeaking { vm.stopSpeaking() } else { vm.toggleMic() }
                    }
                )

                statusBadgePill

                Text(vm.greetingLine)
                    .font(.system(size: 18, weight: .medium, design: .rounded))
                    .foregroundColor(palette.textPrimary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 26)

                quickPromptChips
                    .padding(.top, 8)
            }
            .frame(maxWidth: .infinity)
            .padding(.bottom, 24)
        }
    }

    private var compactCoreHeader: some View {
        HStack(spacing: 12) {
            LivingNeuralCoreView(
                state: liveState,
                amplitude: voice.amplitude,
                palette: palette,
                size: 58,
                onTap: {
                    if voice.isSpeaking { vm.stopSpeaking() } else { vm.toggleMic() }
                }
            )
            VStack(alignment: .leading, spacing: 3) {
                statusBadgePill
                if liveState == .thinking {
                    Text(vm.statusLine)
                        .font(.caption)
                        .foregroundColor(palette.textMuted)
                }
            }
            Spacer()
            if voice.isSpeaking {
                Button("Stop") { vm.stopSpeaking() }
                    .font(.caption.bold())
                    .foregroundColor(palette.textPrimary)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 5)
                    .background(palette.danger.opacity(0.28))
                    .clipShape(Capsule())
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    private var statusBadgePill: some View {
        let dotColor: Color
        let label: String
        switch liveState {
        case .listening:
            dotColor = palette.listenCyan
            label = "LISTENING · Speak now"
        case .thinking:
            dotColor = palette.primary
            label = vm.statusLine
        case .speaking:
            dotColor = palette.secondary
            label = "SPEAKING · Tap core to interrupt"
        case .error:
            dotColor = palette.danger
            label = vm.statusLine
        case .idle:
            if voice.isWakeArmed {
                dotColor = palette.listenGreen
                label = "Hey FRIDAY · Ready"
            } else {
                dotColor = palette.textMuted
                label = "Tap core to speak"
            }
        }

        return HStack(spacing: 6) {
            Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
            Text(label)
                .font(.system(size: 12, weight: .semibold, design: .rounded))
                .foregroundColor(liveState == .listening ? palette.listenCyan : palette.textPrimary.opacity(0.88))
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 5)
        .background(
            (liveState == .listening ? palette.listenCyan.opacity(0.14) : palette.surfaceCard.opacity(0.75))
        )
        .overlay(
            Capsule().stroke(
                liveState == .listening ? palette.listenCyan.opacity(0.55) : palette.surfaceBorder,
                lineWidth: 1
            )
        )
        .clipShape(Capsule())
    }

    private var quickPromptChips: some View {
        let detected = vm.weather?.locationLabel.components(separatedBy: ",").first?.trimmingCharacters(in: .whitespaces)
        let activeCity = (detected?.isEmpty == false ? detected! : (vm.settings.defaultCity.components(separatedBy: ",").first ?? "Bacolod"))
        let prompts = [
            "Valorant live scores",
            "Weather in \(activeCity)",
            "Play Multo on Spotify",
            "Philippines news",
        ]
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(prompts, id: \.self) { chip in
                    Button {
                        vm.submitPrompt(chip)
                    } label: {
                        Text(chip)
                            .font(.system(size: 12, weight: .medium, design: .rounded))
                            .foregroundColor(palette.textPrimary.opacity(0.92))
                            .padding(.horizontal, 13)
                            .padding(.vertical, 8)
                            .background(palette.surfaceCard)
                            .overlay(Capsule().stroke(palette.surfaceBorder, lineWidth: 1))
                            .clipShape(Capsule())
                    }
                }
            }
            .padding(.horizontal, 18)
        }
    }

    // MARK: - Conversation Feed (Structured Frosted Cards)
    private var conversationFeed: some View {
        ScrollViewReader { proxy in
            ScrollView(showsIndicators: false) {
                LazyVStack(spacing: 12) {
                    ForEach(vm.messages) { msg in
                        messageCard(msg)
                            .id(msg.id)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .onChange(of: vm.messages.count) { _ in
                if let last = vm.messages.last {
                    withAnimation(.easeOut(duration: 0.25)) {
                        proxy.scrollTo(last.id, anchor: .bottom)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func messageCard(_ msg: FridayChatMessage) -> some View {
        if msg.role == .user {
            HStack {
                Spacer(minLength: 48)
                VStack(alignment: .trailing, spacing: 4) {
                    Text(msg.content)
                        .font(.system(size: 15, weight: .regular, design: .rounded))
                        .foregroundColor(.white)
                    if let badge = msg.attachmentSummary {
                        Text(badge)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundColor(palette.listenCyan.opacity(0.85))
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(
                    LinearGradient(
                        colors: [palette.primary.opacity(0.42), palette.secondary.opacity(0.28)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .overlay(RoundedRectangle(cornerRadius: 18).stroke(palette.primary.opacity(0.45), lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 18))
            }
        } else {
            let blocks = msg.content
                .components(separatedBy: "\n\n")
                .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty }
            let footer = sourceFooter(for: msg)

            VStack(alignment: .leading, spacing: 8) {
                ForEach(Array(blocks.enumerated()), id: \.offset) { idx, block in
                    VStack(alignment: .leading, spacing: 6) {
                        Text(block)
                            .font(.system(size: 15, weight: .regular, design: .rounded))
                            .foregroundColor(msg.isError ? palette.danger : palette.textPrimary)
                            .fixedSize(horizontal: false, vertical: true)

                        if idx == blocks.count - 1 && !footer.isEmpty {
                            Text(footer)
                                .font(.system(size: 10, weight: .medium, design: .monospaced))
                                .foregroundColor(palette.textMuted.opacity(0.70))
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 15)
                    .padding(.vertical, 12)
                    .background(palette.surfaceCard)
                    .overlay(
                        RoundedRectangle(cornerRadius: 18)
                            .stroke(msg.isError ? palette.danger.opacity(0.45) : palette.surfaceBorder, lineWidth: 1)
                    )
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                }
            }
        }
    }

    private func sourceFooter(for msg: FridayChatMessage) -> String {
        let timeFmt = DateFormatter()
        timeFmt.dateFormat = "h:mm a"
        let timeStr = timeFmt.string(from: Date(timeIntervalSince1970: Double(msg.timestampMs) / 1000.0))

        let sources: [String] = msg.toolTrace.compactMap { trace in
            switch trace.toolName {
            case FridayToolName.valorantEsports: return "VLR.gg · Riot"
            case FridayToolName.getWeather: return "Open-Meteo"
            case FridayToolName.playMusic, FridayToolName.musicCharts: return "Spotify"
            case FridayToolName.gamingCommunity: return "GamerPower"
            case FridayToolName.worldMonitor, FridayToolName.webResearch: return "Google News PH"
            case FridayToolName.addNote, FridayToolName.listNotes, FridayToolName.saveMemory, FridayToolName.calculate: return "Local"
            default: return nil
            }
        }
        let unique = Array(NSOrderedSet(array: sources)) as? [String] ?? []
        if unique.isEmpty {
            return timeStr
        }
        return "\(unique.joined(separator: " · ")) · \(timeStr)"
    }

    // MARK: - Unmistakable Live 11-Bar Emerald-Cyan Listening Dock
    private var liveListeningDock: some View {
        VStack(spacing: 10) {
            HStack(spacing: 8) {
                Circle()
                    .fill(palette.listenCyan)
                    .frame(width: 8, height: 8)
                Text(voice.liveTranscript.isEmpty ? "Listening · Speak naturally (2.2s pause tolerance)" : voice.liveTranscript)
                    .font(.system(size: 13, weight: .semibold, design: .rounded))
                    .foregroundColor(palette.textPrimary)
                    .lineLimit(2)
                Spacer()
                Button {
                    vm.toggleMic()
                } label: {
                    Text("Send")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(.black)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(palette.listenCyan)
                        .clipShape(Capsule())
                }
            }

            TimelineView(.animation(minimumInterval: 1.0 / 24.0)) { tl in
                let t = tl.date.timeIntervalSinceReferenceDate
                HStack(spacing: 5) {
                    ForEach(0..<11, id: \.self) { idx in
                        let wave = abs(sin(t * 5.2 + Double(idx) * 0.55))
                        let level = max(0.18, min(1.0, Double(voice.amplitude) * 1.35 + wave * 0.42))
                        Capsule()
                            .fill(
                                LinearGradient(
                                    colors: [palette.listenGreen, palette.listenCyan],
                                    startPoint: .bottom,
                                    endPoint: .top
                                )
                            )
                            .frame(width: 5, height: CGFloat(8.0 + level * 26.0))
                    }
                }
                .frame(height: 36)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .background(palette.listenGreen.opacity(0.14))
        .overlay(
            RoundedRectangle(cornerRadius: 24)
                .stroke(palette.listenCyan.opacity(0.55), lineWidth: 1.3)
        )
        .clipShape(RoundedRectangle(cornerRadius: 24))
    }

    // MARK: - Minimalist Floating Composer
    private var composerBar: some View {
        HStack(spacing: 10) {
            TextField("Ask FRIDAY anything…", text: $inputText, axis: .vertical)
                .lineLimit(1...4)
                .font(.system(size: 15, design: .rounded))
                .foregroundColor(palette.textPrimary)
                .focused($isComposerFocused)
                .submitLabel(.send)
                .onSubmit { sendText() }

            if inputText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                Button {
                    vm.toggleMic()
                } label: {
                    Image(systemName: "mic.fill")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                        .frame(width: 38, height: 38)
                        .background(
                            LinearGradient(
                                colors: [palette.primary, palette.secondary],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .clipShape(Circle())
                }
                .accessibilityLabel("Start voice listening")
            } else {
                Button {
                    sendText()
                } label: {
                    Image(systemName: "arrow.up")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                        .frame(width: 38, height: 38)
                        .background(palette.primary)
                        .clipShape(Circle())
                }
                .accessibilityLabel("Send message")
            }
        }
        .padding(.leading, 16)
        .padding(.trailing, 8)
        .padding(.vertical, 8)
        .background(palette.surfaceCard)
        .overlay(RoundedRectangle(cornerRadius: 26).stroke(palette.surfaceBorder, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 26))
    }

    private func sendText() {
        let trimmed = inputText.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        inputText = ""
        isComposerFocused = false
        vm.submitPrompt(trimmed)
    }
}

private struct ChatHistorySheet: View {
    @ObservedObject var vm: FridayViewModel
    let palette: FridayPalette
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        vm.startNewSession()
                        dismiss()
                    } label: {
                        Label("New Conversation", systemImage: "plus.bubble.fill")
                            .foregroundColor(palette.primary)
                    }
                }

                Section("Saved Conversations") {
                    ForEach(vm.sessions) { session in
                        Button {
                            vm.selectSession(session)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text(session.title)
                                        .font(.subheadline.weight(session.id == vm.activeSessionId ? .bold : .regular))
                                        .foregroundColor(.primary)
                                        .lineLimit(1)
                                    Text("\(session.messageCount) messages")
                                        .font(.caption)
                                        .foregroundColor(.secondary)
                                }
                                Spacer()
                                if session.id == vm.activeSessionId {
                                    Image(systemName: "checkmark.circle.fill")
                                        .foregroundColor(palette.primary)
                                }
                            }
                        }
                        .swipeActions {
                            Button(role: .destructive) {
                                vm.deleteSession(session)
                            } label: {
                                Label("Delete", systemImage: "trash")
                            }
                        }
                    }
                }
            }
            .navigationTitle("Chat History")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
