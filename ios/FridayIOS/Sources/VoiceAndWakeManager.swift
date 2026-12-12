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

    var onCommandCaptured: ((String) -> Void)?
    var onWakeTriggered: ((String) -> Void)?

    private let speechRecognizer = SFSpeechRecognizer(locale: Locale(identifier: "en-US"))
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
    private var wakeDesired = false
    private var mode: CaptureMode = .idle
    private var latestPartial = ""

    private enum CaptureMode {
        case idle
        case wakeStandby
        case activeCommand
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
        playChime(twoNote: playWakeChime)

        mode = .activeCommand
        isListening = true
        isWakeArmed = false
        liveTranscript = ""
        latestPartial = ""

        startRecognitionSession(for: .activeCommand)

        maxDurationTimer?.cancel()
        maxDurationTimer = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 20_000_000_000)
            guard !Task.isCancelled else { return }
            self?.finishActiveCommand()
        }
        resetSilenceTimer(delayNs: 4_500_000_000)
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

    // MARK: - Speech Output (ElevenLabs Neural + Apple Speech Fallback)
    func speak(text: String, settings: FridaySettings, elevenLabsKey: String?) {
        let clean = ElevenLabsClient.sanitizeForSpeech(text)
        guard !clean.isEmpty else { return }
        stopSpeaking()
        pauseWakeForBusyState()
        isSpeaking = true

        if settings.voiceEngine == .elevenLabs,
           let key = elevenLabsKey?.trimmingCharacters(in: .whitespacesAndNewlines),
           !key.isEmpty {
            Task { [weak self] in
                guard let self else { return }
                do {
                    let mp3 = try await elevenLabs.synthesize(
                        text: clean,
                        apiKey: key,
                        voiceId: settings.elevenLabsVoiceId,
                        modelId: settings.elevenLabsModelId
                    )
                    try self.playMp3Data(mp3)
                } catch {
                    self.speakWithAppleSynthesizer(clean)
                }
            }
        } else {
            speakWithAppleSynthesizer(clean)
        }
    }

    func stopSpeaking() {
        audioPlayer?.stop()
        audioPlayer = nil
        if synthesizer.isSpeaking {
            synthesizer.stopSpeaking(at: .immediate)
        }
        isSpeaking = false
    }

    private func playMp3Data(_ data: Data) throws {
        let session = AVAudioSession.sharedInstance()
        try session.setCategory(.playback, mode: .spokenAudio, options: [.duckOthers])
        try session.setActive(true)
        let player = try AVAudioPlayer(data: data)
        player.delegate = self
        player.prepareToPlay()
        self.audioPlayer = player
        player.play()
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
            permissionBanner = "Apple Speech Recognition is currently unavailable on this device."
            stopAudioCapture()
            return
        }

        do {
            let audioSession = AVAudioSession.sharedInstance()
            try audioSession.setCategory(.playAndRecord, mode: .measurement, options: [.defaultToSpeaker, .allowBluetooth])
            try audioSession.setActive(true, options: .notifyOthersOnDeactivation)

            let request = SFSpeechAudioBufferRecognitionRequest()
            request.shouldReportPartialResults = true
            if recognizer.supportsOnDeviceRecognition {
                request.requiresOnDeviceRecognition = (targetMode == .wakeStandby)
            }
            self.recognitionRequest = request

            let inputNode = audioEngine.inputNode
            inputNode.removeTap(onBus: 0)
            let format = inputNode.outputFormat(forBus: 0)
            inputNode.installTap(onBus: 0, bufferSize: 1024, format: format) { [weak self] buffer, _ in
                request.append(buffer)
                let rms = Self.computeRms(buffer: buffer)
                Task { @MainActor [weak self] in
                    self?.amplitude = min(1.0, rms * 8.5)
                }
            }

            audioEngine.prepare()
            try audioEngine.start()

            recognitionTask = recognizer.recognitionTask(with: request) { [weak self] result, error in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    if let result {
                        let text = result.bestTranscription.formattedString
                        self.handleTranscriptUpdate(text: text, isFinal: result.isFinal)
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
            stopAudioCapture()
        }
    }

    private func handleTranscriptUpdate(text: String, isFinal: Bool) {
        switch mode {
        case .wakeStandby:
            let match = WakeWordMatcher.extractWakeCommand(from: text)
            if match.matched {
                stopAudioCapture()
                playChime(twoNote: true)
                onWakeTriggered?(match.command)
            }
        case .activeCommand:
            let cleaned = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if !cleaned.isEmpty {
                latestPartial = cleaned
                liveTranscript = cleaned
                // Generous 2.2s natural pause tolerance — never cuts off mid-sentence!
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

    // MARK: - Synthesized Futuristic Wake Chime (In-Memory PCM WAV)
    private func playChime(twoNote: Bool) {
        let wav = Self.synthesizeChimeWav(twoNote: twoNote)
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playAndRecord, mode: .default, options: [.defaultToSpeaker, .allowBluetooth, .mixWithOthers])
            try session.setActive(true)
            let p = try AVAudioPlayer(data: wav)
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
                    freq = 587.33 // D5
                    let progress = Double(i) / Double(max(1, split))
                    env = sin(progress * .pi)
                } else {
                    freq = 880.0 // A5
                    let progress = Double(i - split) / Double(max(1, count - split))
                    env = sin(progress * .pi)
                }
            } else {
                freq = 880.0
                let progress = Double(i) / Double(max(1, count))
                env = sin(progress * .pi)
            }
            let sample = (sin(2.0 * .pi * freq * t) * 0.75 + sin(4.0 * .pi * freq * t) * 0.25) * env * 0.42
            var intSample = Int16(max(-32767, min(32767, sample * 32767.0))).littleEndian
            pcm.append(Data(bytes: &intSample, count: 2))
        }

        // Standard 44-byte RIFF PCM WAV header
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
            self?.isSpeaking = false
            self?.resumeWakeIfNeeded()
        }
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        Task { @MainActor [weak self] in
            self?.isSpeaking = false
            self?.resumeWakeIfNeeded()
        }
    }
}
