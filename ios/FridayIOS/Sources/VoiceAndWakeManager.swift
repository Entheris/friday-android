import AVFoundation
import Foundation
import Speech
import FridayCore

@MainActor
final class VoiceAndWakeManager: NSObject, ObservableObject {
    @Published var isListening = false
    @Published var isWakeArmed = false
    @Published var isSpeaking = false
    @Published var liveTranscript = ""
    @Published var amplitude: Float = 0.0
    @Published var permissionBanner: String?
    @Published var lastVoiceDiagnostics: String = ""

    var onCommandCaptured: ((String) -> Void)?
    var onWakeTriggered: ((String) -> Void)?
    var onSpeakingFinished: (() -> Void)?

    private var speechLocaleIdentifier: String = "en-PH"
    private var speechRecognizer: SFSpeechRecognizer? = VoiceAndWakeManager.makeRecognizer(for: "en-PH")
    private var dynamicContextualTerms: [String] = []
    private let audioEngine = AVAudioEngine()
    private var recognitionRequest: SFSpeechAudioBufferRecognitionRequest?
    private var recognitionTask: SFSpeechRecognitionTask?
    private let synthesizer = AVSpeechSynthesizer()
    private var audioPlayer: AVAudioPlayer?
    private var chimePlayer: AVAudioPlayer?
    private let elevenLabs = ElevenLabsClient()

    private var silenceTimer: Task<Void, Never>?
    private var maxDurationTimer: Task<Void, Never>?
    private var wakeRestartTask: Task<Void, Never>?
    private var speakTask: Task<Void, Never>?
    private var wakeDesired = false
    private var mode: CaptureMode = .idle
    private var latestPartial = ""

    private enum CaptureMode {
        case idle
        case wakeStandby
        case activeCommand
    }

    private static let baseContextualStrings: [String] = [
        "FRIDAY", "Hey FRIDAY", "Spotify", "Apple Music", "YouTube Music",
        "Valorant", "VCT", "PRX", "Paper Rex", "LOUD", "ENVY", "Fnatic", "Sentinels",
        "Bacolod", "Bacolod City", "Negros", "Philippines", "Manila", "Cebu",
        "Isa Lang", "Arthur Nery", "Pagsamo", "Higa", "Binhi", "Multo", "Cup of Joe",
        "Tingin", "Dionela", "Marilag", "Sining", "TJ Monterde", "Palagi", "Maki", "Dilaw",
        "BINI", "Pantropiko", "Salamin", "Hev Abi", "Zack Tabudlo", "Ben&Ben", "SB19",
        "Earl Agustin", "Tibok", "Rob Deniel", "Adie", "Moira", "Sunkissed Lola", "Pasilyo",
        "Lola Amour", "Raining in Manila", "December Avenue", "Eraserheads", "Parokya ni Edgar",
        "Ricky Montgomery", "Mr Loverman", "NIKI", "Bruno Mars", "Lady Gaga", "SZA",
    ]

    private static func makeRecognizer(for localeId: String) -> SFSpeechRecognizer? {
        let trimmed = localeId.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty && trimmed != "auto" {
            if let r = SFSpeechRecognizer(locale: Locale(identifier: trimmed)) {
                return r
            }
        }
        return SFSpeechRecognizer(locale: Locale.current)
            ?? SFSpeechRecognizer(locale: Locale(identifier: "en-PH"))
            ?? SFSpeechRecognizer(locale: Locale(identifier: "en-US"))
    }

    func setSpeechLocale(_ localeId: String) {
        speechLocaleIdentifier = localeId
        speechRecognizer = Self.makeRecognizer(for: localeId)
    }

    func updateContextualVocabulary(_ terms: [String]) {
        dynamicContextualTerms = terms
    }

    override init() {
        super.init()
        synthesizer.delegate = self
    }

    func requestPermissions() async -> Bool {
        let micGranted = await withCheckedContinuation { cont in
            AVAudioSession.sharedInstance().requestRecordPermission { ok in
                cont.resume(returning: ok)
            }
        }
        guard micGranted else {
            permissionBanner = "Microphone permission is off. Enable it in iPhone Settings → FRIDAY."
            return false
        }
        let speechStatus = await withCheckedContinuation { cont in
            SFSpeechRecognizer.requestAuthorization { status in
                cont.resume(returning: status)
            }
        }
        guard speechStatus == .authorized else {
            permissionBanner = "Speech Recognition permission is off. Enable it in iPhone Settings → FRIDAY."
            return false
        }
        permissionBanner = nil
        return true
    }

    func setWakeWordEnabled(_ enabled: Bool) {
        wakeDesired = enabled
        if enabled {
            Task {
                guard await requestPermissions() else { return }
                if mode == .idle && !isSpeaking {
                    startWakeStandby()
                }
            }
        } else {
            wakeRestartTask?.cancel()
            if mode == .wakeStandby {
                stopAudioCapture()
            }
            isWakeArmed = false
        }
    }

    func toggleActiveListening() {
        if mode == .activeCommand {
            finishActiveCommand()
        } else {
            Task {
                guard await requestPermissions() else { return }
                startActiveCommand(playWakeChime: false)
            }
        }
    }

    func startActiveCommand(playWakeChime: Bool) {
        stopSpeaking()
        stopAudioCapture()

        mode = .activeCommand
        isListening = true
        isWakeArmed = false
        liveTranscript = ""
        latestPartial = ""

        // Configure audio session ONCE cleanly before chime + recording to prevent AVAudioEngine conflicts
        do {
            let audioSession = AVAudioSession.sharedInstance()
            try audioSession.setCategory(
                .playAndRecord,
                mode: .default,
                options: [.defaultToSpeaker, .allowBluetooth, .mixWithOthers]
            )
            try audioSession.setActive(true, options: .notifyOthersOnDeactivation)
        } catch {
            permissionBanner = "Audio session error: \(error.localizedDescription)"
        }

        playChimeOnActiveSession(twoNote: playWakeChime)
        startRecognitionSession(for: .activeCommand)

        maxDurationTimer?.cancel()
        maxDurationTimer = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 20_000_000_000)
            guard !Task.isCancelled else { return }
            self?.finishActiveCommand()
        }
        resetSilenceTimer(delayNs: 5_500_000_000)
    }

    func stopListening() {
        stopAudioCapture()
        resumeWakeIfNeeded()
    }

    func pauseWakeForBusyState() {
        wakeRestartTask?.cancel()
        if mode == .wakeStandby {
            stopAudioCapture()
        }
        isWakeArmed = false
    }

    func resumeWakeIfNeeded() {
        guard wakeDesired, mode == .idle, !isSpeaking else { return }
        wakeRestartTask?.cancel()
        wakeRestartTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 450_000_000)
            guard !Task.isCancelled else { return }
            self?.startWakeStandby()
        }
    }

    // MARK: - Speech Output (ElevenLabs Neural via Temp MP3 File + Apple Speech Fallback)
    func speak(text: String, settings: FridaySettings, elevenLabsKey: String?, allowFallbackToApple: Bool = true) {
        let clean = ElevenLabsClient.sanitizeForSpeech(text)
        guard !clean.isEmpty else {
            onSpeakingFinished?()
            return
        }
        stopSpeaking()
        pauseWakeForBusyState()
        isSpeaking = true

        if settings.voiceEngine == .elevenLabs {
            let key = (elevenLabsKey ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            if key.isEmpty {
                lastVoiceDiagnostics = "ElevenLabs key not saved — using Apple Speech fallback."
                if allowFallbackToApple {
                    speakWithAppleSynthesizer(clean)
                } else {
                    finishSpeakingState()
                }
                return
            }

            lastVoiceDiagnostics = "Synthesizing ElevenLabs (\(settings.elevenLabsVoiceName))…"
            speakTask = Task { [weak self] in
                guard let self else { return }
                do {
                    let mp3 = try await elevenLabs.synthesize(
                        text: clean,
                        apiKey: key,
                        voiceId: settings.elevenLabsVoiceId,
                        modelId: settings.elevenLabsModelId
                    )
                    guard !Task.isCancelled else { return }
                    try self.playMp3ViaTempFile(mp3)
                    self.lastVoiceDiagnostics = "Playing ElevenLabs (\(settings.elevenLabsVoiceName) · \(mp3.count / 1024) KB)"
                } catch {
                    guard !Task.isCancelled else { return }
                    self.lastVoiceDiagnostics = "ElevenLabs failed: \(error.localizedDescription)"
                    if allowFallbackToApple {
                        self.speakWithAppleSynthesizer(clean)
                    } else {
                        self.finishSpeakingState()
                    }
                }
            }
        } else {
            lastVoiceDiagnostics = "Playing Apple Speech"
            speakWithAppleSynthesizer(clean)
        }
    }

    func stopSpeaking() {
        speakTask?.cancel()
        speakTask = nil
        audioPlayer?.stop()
        audioPlayer = nil
        if synthesizer.isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }
        isSpeaking = false
    }

    private func finishSpeakingState() {
        isSpeaking = false
        onSpeakingFinished?()
        resumeWakeIfNeeded()
    }

    /// Writes ElevenLabs MP3 bytes to a temporary `.mp3` file so iOS AVAudioPlayer
    /// always detects the MPEG layer-3 container reliably (avoids OSStatus 'typ?' on raw Data).
    private func playMp3ViaTempFile(_ data: Data) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try session.setActive(true)

        let tmpURL = FileManager.default.temporaryDirectory.appendingPathComponent("friday_elevenlabs_tts.mp3")
        try data.write(to: tmpURL, options: .atomic)

        let player = try AVAudioPlayer(contentsOf: tmpURL, fileTypeHint: AVFileType.mp3.rawValue)
        player.delegate = self
        player.volume = 1.0
        guard player.prepareToPlay(), player.play() else {
            throw NSError(domain: "FridayAudio", code: -1, userInfo: [NSLocalizedDescriptionKey: "iOS AVAudioPlayer refused to start MP3 playback."])
        }
        self.audioPlayer = player
    }

    private func speakWithAppleSynthesizer(_ text: String) {
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try? session.setActive(true)

        let utterance = AVSpeechUtterance(string: text)
        utterance.rate = 0.51
        utterance.pitchMultiplier = 1.02
        if let voice = AVSpeechSynthesisVoice.speechVoices().first(where: {
            ($0.language == "en-GB" || $0.language == "en-US") && $0.quality == .enhanced
        }) ?? AVSpeechSynthesisVoice(language: "en-GB") {
            utterance.voice = voice
        }
        synthesizer.speak(utterance)
    }

    // MARK: - Internal Audio & Speech Recognition
    private func startWakeStandby() {
        guard wakeDesired, mode == .idle, !isSpeaking else { return }
        stopAudioCapture()
        mode = .wakeStandby
        isWakeArmed = true
        isListening = false

        do {
            let audioSession = AVAudioSession.sharedInstance()
            try audioSession.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetooth, .mixWithOthers])
            try audioSession.setActive(true, options: .notifyOthersOnDeactivation)
        } catch {
            permissionBanner = "Wake audio session error: \(error.localizedDescription)"
            stopAudioCapture()
            return
        }

        startRecognitionSession(for: .wakeStandby)

        // Recycle iOS 60-second recognition ceiling seamlessly at 45s
        wakeRestartTask?.cancel()
        wakeRestartTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 45_000_000_000)
            guard !Task.isCancelled else { return }
            if self?.mode == .wakeStandby {
                self?.stopAudioCapture()
                self?.startWakeStandby()
            }
        }
    }

    private func startRecognitionSession(for targetMode: CaptureMode) {
        guard let recognizer = speechRecognizer, recognizer.isAvailable else {
            permissionBanner = "Apple Speech Recognition is currently unavailable on this iPhone."
            stopAudioCapture()
            return
        }

        do {
            let request = SFSpeechAudioBufferRecognitionRequest()
            request.shouldReportPartialResults = true
            request.taskHint = (targetMode == .wakeStandby) ? .confirmation : .dictation
            if targetMode == .activeCommand {
                var merged = Self.baseContextualStrings
                merged.append(contentsOf: dynamicContextualTerms)
                request.contextualStrings = Array(merged.prefix(240))
            }
            if recognizer.supportsOnDeviceRecognition {
                // Keep wake standby battery-friendly on-device; let active commands use Apple's richer cloud vocabulary for OPM/names!
                request.requiresOnDeviceRecognition = (targetMode == .wakeStandby)
            }
            self.recognitionRequest = request

            audioEngine.reset()
            let inputNode = audioEngine.inputNode
            inputNode.removeTap(onBus: 0)
            let format = inputNode.outputFormat(forBus: 0)
            guard format.sampleRate > 0 && format.channelCount > 0 else {
                permissionBanner = "Microphone audio input is busy — tap the core again."
                stopAudioCapture()
                return
            }

            inputNode.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
                request.append(buffer)
                let rms = Self.computeRms(buffer: buffer)
                Task { @MainActor [weak self] in
                    self?.amplitude = min(1.0, rms * 8.5)
                }
            }

            audioEngine.prepare()
            try audioEngine.start()
            permissionBanner = nil

            recognitionTask = recognizer.recognitionTask(with: request) { [weak self] result, error in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if let result {
                        let best = self.pickBestTranscription(from: result)
                        self.handleTranscriptUpdate(text: best, isFinal: result.isFinal)
                    }
                    if error != nil {
                        if self.mode == .activeCommand {
                            self.finishActiveCommand()
                        } else if self.mode == .wakeStandby {
                            self.stopAudioCapture()
                            self.resumeWakeIfNeeded()
                        }
                    }
                }
            }
        } catch {
            permissionBanner = "Mic capture failed: \(error.localizedDescription)"
            stopAudioCapture()
        }
    }

    private func pickBestTranscription(from result: SFSpeechRecognitionResult) -> String {
        let primary = result.bestTranscription.formattedString
        let alts = result.transcriptions.prefix(5).map(\.formattedString)
        guard alts.count > 1, mode == .activeCommand else { return primary }
        let vocab = (Self.baseContextualStrings + dynamicContextualTerms)
            .map { $0.lowercased() }
            .filter { $0.count >= 4 }

        var bestText = primary
        var bestBonus = 0
        for (idx, cand) in alts.enumerated() {
            let lower = cand.lowercased()
            let hits = vocab.filter { lower.contains($0) }.count
            // Only override Apple's #1 hypothesis when an alternative cleanly matches known songs/artists/terms
            let score = hits * 10 - idx * 2
            if hits > 0 && score > bestBonus {
                bestBonus = score
                bestText = cand
            }
        }
        return bestText
    }

    private func handleTranscriptUpdate(text: String, isFinal: Bool) {
        switch mode {
        case .wakeStandby:
            let match = WakeWordMatcher.extractWakeCommand(from: text)
            if match.matched {
                stopAudioCapture()
                playChimeOnActiveSession(twoNote: true)
                onWakeTriggered?(match.command)
            }
        case .activeCommand:
            let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !cleaned.isEmpty {
                latestPartial = cleaned
                liveTranscript = cleaned
                resetSilenceTimer(delayNs: 2_200_000_000)
            }
            if isFinal {
                finishActiveCommand()
            }
        case .idle:
            break
        }
    }

    private func resetSilenceTimer(delayNs: UInt64) {
        silenceTimer?.cancel()
        silenceTimer = Task { [weak self] in
            try? await Task.sleep(nanoseconds: delayNs)
            guard !Task.isCancelled else { return }
            self?.finishActiveCommand()
        }
    }

    private func finishActiveCommand() {
        guard mode == .activeCommand else { return }
        let captured = latestPartial.trimmingCharacters(in: .whitespacesAndNewlines)
        stopAudioCapture()
        if !captured.isEmpty {
            onCommandCaptured?(captured)
        } else {
            onSpeakingFinished?()
            resumeWakeIfNeeded()
        }
    }

    private func stopAudioCapture() {
        silenceTimer?.cancel()
        maxDurationTimer?.cancel()
        if audioEngine.isRunning {
            audioEngine.stop()
        }
        audioEngine.inputNode.removeTap(onBus: 0)
        recognitionRequest?.endAudio()
        recognitionRequest = nil
        recognitionTask?.cancel()
        recognitionTask = nil
        mode = .idle
        isListening = false
        isWakeArmed = false
        amplitude = 0
    }

    private nonisolated static func computeRms(buffer: AVAudioPCMBuffer) -> Float {
        guard let data = buffer.floatChannelData?[0] else { return 0 }
        let count = Int(buffer.frameLength)
        guard count > 0 else { return 0 }
        var sum: Float = 0
        for i in 0..<count {
            let s = data[i]
            sum += s * s
        }
        return sqrt(sum / Float(count))
    }

    // MARK: - Synthesized Futuristic Wake Chime (Temp WAV on Active Session)
    private func playChimeOnActiveSession(twoNote: Bool) {
        let wav = Self.synthesizeChimeWav(twoNote: twoNote)
        do {
            let tmpURL = FileManager.default.temporaryDirectory.appendingPathComponent("friday_chime.wav")
            try wav.write(to: tmpURL, options: .atomic)
            let p = try AVAudioPlayer(contentsOf: tmpURL, fileTypeHint: AVFileType.wav.rawValue)
            p.volume = 0.72
            p.prepareToPlay()
            self.chimePlayer = p
            p.play()
        } catch {
            // Silently ignore if audio output is restricted
        }
    }

    private static func synthesizeChimeWav(twoNote: Bool) -> Data {
        let sampleRate = 24000
        let totalMs = twoNote ? 125 : 60
        let count = (sampleRate * totalMs) / 1000
        let split = (sampleRate * 58) / 1000
        var pcm = Data(capacity: count * 2)

        for i in 0..<count {
            let t = Double(i) / Double(sampleRate)
            let freq: Double
            let env: Double
            if twoNote {
                if i < split {
                    freq = 587.33
                    env = sin((Double(i) / Double(max(1, split))) * .pi)
                } else {
                    freq = 880.0
                    env = sin((Double(i - split) / Double(max(1, count - split))) * .pi)
                }
            } else {
                freq = 880.0
                env = sin((Double(i) / Double(max(1, count))) * .pi)
            }
            let sample = (sin(2.0 * .pi * freq * t) * 0.75 + sin(4.0 * .pi * freq * t) * 0.25) * env * 0.42
            var intSample = Int16(max(-32767, min(32767, sample * 32767.0))).littleEndian
            pcm.append(Data(bytes: &intSample, count: 2))
        }

        var header = Data()
        let dataSize = UInt32(pcm.count)
        let chunkSize = UInt32(36 + pcm.count)
        let byteRate = UInt32(sampleRate * 2)
        header.append(contentsOf: "RIFF".utf8)
        header.append(contentsOf: withUnsafeBytes(of: chunkSize.littleEndian) { Array($0) })
        header.append(contentsOf: "WAVEfmt ".utf8)
        header.append(contentsOf: withUnsafeBytes(of: UInt32(16).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt16(1).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt16(1).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt32(sampleRate).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: byteRate.littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt16(2).littleEndian) { Array($0) })
        header.append(contentsOf: withUnsafeBytes(of: UInt16(16).littleEndian) { Array($0) })
        header.append(contentsOf: "data".utf8)
        header.append(contentsOf: withUnsafeBytes(of: dataSize.littleEndian) { Array($0) })
        header.append(pcm)
        return header
    }
}

extension VoiceAndWakeManager: AVAudioPlayerDelegate, AVSpeechSynthesizerDelegate {
    nonisolated func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) {
        Task { @MainActor [weak self] in
            self?.finishSpeakingState()
        }
    }

    nonisolated func audioPlayerDecodeErrorDidOccur(_ player: AVAudioPlayer, error: Error?) {
        Task { @MainActor [weak self] in
            self?.lastVoiceDiagnostics = "Audio decode error: \(error?.localizedDescription ?? "unknown")"
            self?.finishSpeakingState()
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            self?.finishSpeakingState()
        }
    }
}
