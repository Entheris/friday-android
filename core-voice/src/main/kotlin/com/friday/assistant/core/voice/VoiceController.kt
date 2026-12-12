package com.friday.assistant.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.friday.assistant.core.common.DiagnosticStore
import com.friday.assistant.core.common.VoiceEngineMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

data class TtsVoiceOption(
    val name: String,
    val localeTag: String,
    val isNetwork: Boolean,
    val label: String,
)

/**
 * Capability-aware Voice Engine combining:
 * - Studio-quality Neural TTS (Gemini Native Speech / OpenAI Neural TTS) played via Android AudioTrack
 *   with live PCM RMS amplitude driving FRIDAY's visualizer
 * - Seamless offline fallback to high-quality Android TextToSpeech
 * - Capability-checked SpeechRecognizer with instant barge-in
 */
class VoiceController(
    private val context: Context,
    private val diagnostics: DiagnosticStore,
    private val neuralSynthesizer: NeuralVoiceSynthesizer? = null,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var speechPulseJob: Job? = null
    private var neuralPlaybackJob: Job? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var activeMediaPlayer: MediaPlayer? = null

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _amplitude = MutableStateFlow(0f)
    val amplitude: StateFlow<Float> = _amplitude.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _availableVoices = MutableStateFlow<List<TtsVoiceOption>>(emptyList())
    val availableVoices: StateFlow<List<TtsVoiceOption>> = _availableVoices.asStateFlow()

    private val _ttsAvailable = MutableStateFlow(false)
    val ttsAvailable: StateFlow<Boolean> = _ttsAvailable.asStateFlow()

    private val _activeVoiceStatus = MutableStateFlow("")
    val activeVoiceStatus: StateFlow<String> = _activeVoiceStatus.asStateFlow()

    val isSpeechRecognitionAvailable: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    val isOnDeviceRecognitionAvailable: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

    fun initializeTts(preferredVoiceName: String = "", speechRate: Float = 1.02f, pitch: Float = 1.0f) {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    _ttsAvailable.value = true
                    refreshVoices()
                    applyTtsConfig(preferredVoiceName, speechRate, pitch)
                    tts?.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(utteranceId: String?) {
                                _isSpeaking.value = true
                                startSpeakingAmplitudePulse()
                            }

                            override fun onDone(utteranceId: String?) {
                                stopSpeakingPulse()
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(utteranceId: String?) {
                                stopSpeakingPulse()
                            }

                            override fun onError(utteranceId: String?, errorCode: Int) {
                                diagnostics.warn("VoiceController", "System TTS utterance error code=$errorCode")
                                stopSpeakingPulse()
                            }
                        },
                    )
                    diagnostics.info("VoiceController", "System TTS ready (${_availableVoices.value.size} voices detected)")
                } else {
                    ttsReady = false
                    _ttsAvailable.value = false
                    diagnostics.warn("VoiceController", "System TTS unavailable (status=$status); neural/captions mode active.")
                }
            }
        }.onFailure { err ->
            ttsReady = false
            _ttsAvailable.value = false
            diagnostics.error("VoiceController", "System TTS init failed: ${err.message}")
        }
    }

    private fun refreshVoices() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
        val options = voices
            .filter { it.locale?.language?.equals("en", ignoreCase = true) == true }
            .sortedWith(
                compareByDescending<Voice> { scoreSystemVoice(it) }
                    .thenBy { it.name },
            )
            .map { v ->
                TtsVoiceOption(
                    name = v.name,
                    localeTag = v.locale.toLanguageTag(),
                    isNetwork = v.isNetworkConnectionRequired,
                    label = "${v.locale.displayName} • ${v.name.takeLast(18)}${if (v.isNetworkConnectionRequired) " (HD)" else " (offline)"}",
                )
            }
        _availableVoices.value = options
    }

    fun applyTtsConfig(preferredVoiceName: String, speechRate: Float, pitch: Float) {
        val engine = tts ?: return
        if (!ttsReady) return
        engine.setSpeechRate(speechRate.coerceIn(0.6f, 1.8f))
        engine.setPitch(pitch.coerceIn(0.6f, 1.6f))
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())

        val chosen = when {
            preferredVoiceName.isNotBlank() -> voices.firstOrNull { it.name == preferredVoiceName }
            else -> voices.filter { it.locale?.language?.equals("en", ignoreCase = true) == true }
                .maxByOrNull { scoreSystemVoice(it) }
        }
        if (chosen != null) {
            engine.voice = chosen
        } else {
            engine.language = Locale.US
        }
    }

    private fun scoreSystemVoice(v: Voice): Int {
        var score = 0
        val lower = v.name.lowercase()
        val tag = v.locale.toLanguageTag().lowercase()
        val femaleHints = listOf("female", "sfg", "sfb", "iob", "gba", "gbb", "tpf", "iol", "samantha", "karen", "moira", "fiona", "victoria", "neural")
        if (tag.startsWith("en-ie")) score += 45
        if (tag.startsWith("en-gb")) score += 35
        if (tag.startsWith("en-us")) score += 25
        if (femaleHints.any { lower.contains(it) }) score += 30
        if (v.quality >= Voice.QUALITY_VERY_HIGH) score += 35
        else if (v.quality >= Voice.QUALITY_HIGH) score += 20
        if (lower.contains("network") || lower.contains("neural") || lower.contains("hd")) score += 18
        return score
    }

    /**
     * Speaks using the preferred engine (ElevenLabs Neural -> Gemini Neural -> OpenAI Neural -> System TTS fallback).
     */
    fun speak(
        rawText: String,
        mode: VoiceEngineMode = VoiceEngineMode.GEMINI_NEURAL,
        geminiVoice: String = "Aoede",
        openAiVoice: String = "nova",
        elevenLabsVoiceId: String = NeuralVoiceSynthesizer.DEFAULT_ELEVENLABS_VOICE_ID,
        elevenLabsVoiceName: String = "Alice",
        elevenLabsModelId: String = NeuralVoiceSynthesizer.DEFAULT_ELEVENLABS_MODEL_ID,
    ) {
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) return

        stopSpeaking()

        if (mode == VoiceEngineMode.SYSTEM_OFFLINE || neuralSynthesizer == null) {
            speakWithSystemTts(clean)
            return
        }

        neuralPlaybackJob = scope.launch {
            // Use 2-chunk fast-start prefetch for ElevenLabs & OpenAI; keep 1 request per reply on Gemini free-tier TTS
            val (firstChunk, remainingChunk) = if (mode == VoiceEngineMode.OPENAI_NEURAL || mode == VoiceEngineMode.ELEVENLABS_NEURAL) {
                splitForFastStart(clean)
            } else {
                clean to ""
            }

            suspend fun synth(segment: String): Result<SynthesizedAudio> = when (mode) {
                VoiceEngineMode.ELEVENLABS_NEURAL -> neuralSynthesizer.synthesizeWithElevenLabs(
                    text = segment,
                    voiceId = elevenLabsVoiceId,
                    modelId = elevenLabsModelId,
                    voiceLabel = elevenLabsVoiceName,
                )
                VoiceEngineMode.GEMINI_NEURAL -> neuralSynthesizer.synthesizeWithGemini(segment, geminiVoice)
                VoiceEngineMode.OPENAI_NEURAL -> neuralSynthesizer.synthesizeWithOpenAi(segment, openAiVoice)
                VoiceEngineMode.SYSTEM_OFFLINE -> Result.failure(IllegalStateException("Offline mode"))
            }

            val firstResult = synth(firstChunk)
            if (firstResult.isFailure) {
                val msg = firstResult.exceptionOrNull()?.message.orEmpty()
                diagnostics.warn("VoiceController", "Neural TTS ($mode) fallback to device TTS: $msg")
                _activeVoiceStatus.value = if (msg.contains("429") || msg.contains("quota", ignoreCase = true)) {
                    "${mode.label} quota reached · using HD Device TTS"
                } else {
                    "Device HD TTS fallback (${msg.take(58)})"
                }
                if (isActive) {
                    speakWithSystemTts(clean)
                }
                return@launch
            }

            val firstAudio = firstResult.getOrThrow()
            _activeVoiceStatus.value = "Neural voice (${firstAudio.engineLabel})"

            // Prefetch remaining paragraph in parallel while the opening sentences play aloud!
            val nextDeferred = if (remainingChunk.isNotBlank() && isActive) {
                async { synth(remainingChunk) }
            } else {
                null
            }

            playSynthesizedAudio(firstAudio, keepSpeakingState = nextDeferred != null)

            if (nextDeferred != null && isActive) {
                val secondResult = nextDeferred.await()
                secondResult.fold(
                    onSuccess = { nextAudio ->
                        if (isActive) {
                            playSynthesizedAudio(nextAudio, keepSpeakingState = false)
                        }
                    },
                    onFailure = { err ->
                        diagnostics.warn("VoiceController", "Neural TTS chunk 2 falling back to device TTS: ${err.message}")
                        _isSpeaking.value = false
                        _amplitude.value = 0f
                        if (isActive) {
                            speakWithSystemTts(remainingChunk)
                        }
                    },
                )
            }
        }
    }

    private fun playSynthesizedAudio(audio: SynthesizedAudio, keepSpeakingState: Boolean = false) {
        when (audio.format) {
            SynthesizedAudioFormat.PCM_16BIT -> playPcmWithLiveAmplitude(audio, keepSpeakingState)
            SynthesizedAudioFormat.MP3 -> playMp3WithLiveAmplitude(audio, keepSpeakingState)
        }
    }

    private fun playMp3WithLiveAmplitude(audio: SynthesizedAudio, keepSpeakingState: Boolean = false) {
        val bytes = audio.pcm16Bytes
        if (bytes.size < 64) return
        val tempFile = File(context.cacheDir, "friday_el_${UUID.randomUUID()}.mp3")
        val doneLatch = CountDownLatch(1)
        var player: MediaPlayer? = null
        try {
            tempFile.writeBytes(bytes)
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                setDataSource(tempFile.absolutePath)
                setOnCompletionListener { doneLatch.countDown() }
                setOnErrorListener { _, _, _ ->
                    doneLatch.countDown()
                    true
                }
                prepare()
            }
            activeMediaPlayer = player
            _isSpeaking.value = true
            startSpeakingAmplitudePulse()
            player.start()
            // Wait up to 90s or until barge-in stopSpeaking() cancels activeMediaPlayer
            while (activeMediaPlayer === player && !doneLatch.await(60, TimeUnit.MILLISECONDS)) {
                if (!runCatching { player.isPlaying }.getOrDefault(false)) break
            }
        } catch (t: Throwable) {
            diagnostics.warn("VoiceController", "MP3 neural playback interrupted: ${t.message}")
        } finally {
            runCatching {
                player?.stop()
                player?.release()
            }
            if (activeMediaPlayer === player) {
                activeMediaPlayer = null
            }
            runCatching { tempFile.delete() }
            if (!keepSpeakingState) {
                stopSpeakingPulse()
            }
        }
    }

    private fun playPcmWithLiveAmplitude(audio: SynthesizedAudio, keepSpeakingState: Boolean = false) {
        val pcm = audio.pcm16Bytes
        if (pcm.size < 4) return

        val minBuf = AudioTrack.getMinBufferSize(
            audio.sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(audio.sampleRateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeAudioTrack = track
        _isSpeaking.value = true

        try {
            track.play()
            // Stream in ~40ms chunks so the visualizer dances live to EVERY syllable & pause!
            val bytesPerChunk = ((audio.sampleRateHz * 2) / 25).coerceAtLeast(1024) and -2
            var offset = 0
            while (offset < pcm.size && activeAudioTrack === track) {
                val len = minOf(bytesPerChunk, pcm.size - offset)
                val written = track.write(pcm, offset, len)
                if (written <= 0) break

                // Compute real RMS amplitude of the chunk we just sent to the speaker
                var sumSq = 0.0
                var i = offset
                val end = offset + written - 1
                var samples = 0
                while (i < end) {
                    val lo = pcm[i].toInt() and 0xFF
                    val hi = pcm[i + 1].toInt()
                    val sample = ((hi shl 8) or lo).toShort() / 32768.0
                    sumSq += sample * sample
                    samples++
                    i += 2
                }
                if (samples > 0) {
                    val rms = sqrt(sumSq / samples).toFloat()
                    _amplitude.value = (rms * 4.2f).coerceIn(0.08f, 1f)
                }
                offset += written
            }
            // Drain buffered hardware audio cleanly without clipping the final syllable,
            // while remaining immediately responsive to barge-in stopSpeaking().
            val totalFrames = pcm.size / 2
            var waitedMs = 0
            while (activeAudioTrack === track && waitedMs < 650) {
                val played = runCatching { track.playbackHeadPosition }.getOrDefault(totalFrames)
                if (played >= totalFrames) break
                Thread.sleep(35)
                waitedMs += 35
            }
        } catch (t: Throwable) {
            diagnostics.warn("VoiceController", "AudioTrack playback interrupted: ${t.message}")
        } finally {
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            if (activeAudioTrack === track) {
                activeAudioTrack = null
            }
            if (!keepSpeakingState) {
                _isSpeaking.value = false
                _amplitude.value = 0f
            }
        }
    }

    private fun speakWithSystemTts(cleanText: String) {
        val engine = tts ?: return
        if (!ttsReady) return
        val utteranceId = "friday-${UUID.randomUUID()}"
        engine.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stopSpeaking() {
        neuralPlaybackJob?.cancel()
        neuralPlaybackJob = null
        activeAudioTrack?.let { track ->
            activeAudioTrack = null
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
        }
        activeMediaPlayer?.let { mp ->
            activeMediaPlayer = null
            runCatching {
                mp.stop()
                mp.release()
            }
        }
        tts?.stop()
        stopSpeakingPulse()
    }

    fun startListening(
        onFinalTranscript: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (!isSpeechRecognitionAvailable) {
            onError("No Android SpeechRecognizer service is installed on this phone. Type your request below instead.")
            return
        }

        stopSpeaking()
        startListeningInternal(
            onFinalTranscript = onFinalTranscript,
            onError = onError,
            retriedBusy = false,
        )
    }

    private fun startListeningInternal(
        onFinalTranscript: (String) -> Unit,
        onError: (String) -> Unit,
        retriedBusy: Boolean,
    ) {
        mainHandler.post {
            runCatching {
                runCatching {
                    speechRecognizer?.cancel()
                    speechRecognizer?.destroy()
                }
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                speechRecognizer = recognizer
                _partialTranscript.value = ""
                _isListening.value = true

                var delivered = false

                recognizer.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            _amplitude.value = 0.15f
                        }

                        override fun onBeginningOfSpeech() {}

                        override fun onRmsChanged(rmsdB: Float) {
                            val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                            _amplitude.value = normalized
                        }

                        override fun onBufferReceived(buffer: ByteArray?) {}

                        override fun onEndOfSpeech() {
                            _amplitude.value = 0.05f
                        }

                        override fun onError(error: Int) {
                            // Android SpeechRecognizer occasionally fires a trailing ERROR_NO_MATCH or
                            // ERROR_CLIENT right after delivering valid onResults; ignore late duplicates.
                            if (delivered) return
                            val partialFallback = _partialTranscript.value.trim()
                            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && !retriedBusy) {
                                diagnostics.warn("VoiceController", "SpeechRecognizer busy; resetting and retrying once.")
                                mainHandler.postDelayed({
                                    startListeningInternal(
                                        onFinalTranscript = onFinalTranscript,
                                        onError = onError,
                                        retriedBusy = true,
                                    )
                                }, 260L)
                                return
                            }
                            if ((error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) &&
                                partialFallback.length >= 2
                            ) {
                                delivered = true
                                _isListening.value = false
                                _amplitude.value = 0f
                                _partialTranscript.value = ""
                                diagnostics.info("VoiceController", "Recovered partial transcript on SpeechRecognizer error=$error")
                                onFinalTranscript(partialFallback)
                                return
                            }
                            delivered = true
                            _isListening.value = false
                            _amplitude.value = 0f
                            val message = mapSpeechError(error)
                            diagnostics.warn("VoiceController", "SpeechRecognizer error=$error ($message)")
                            onError(message)
                        }

                        override fun onResults(results: Bundle?) {
                            if (delivered) return
                            delivered = true
                            _isListening.value = false
                            _amplitude.value = 0f
                            val best = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                                .ifEmpty { _partialTranscript.value.trim() }
                            _partialTranscript.value = ""
                            if (best.isNotEmpty()) {
                                onFinalTranscript(best)
                            } else {
                                onError("Didn't catch any words. Tap the orb to try again.")
                            }
                        }

                        override fun onPartialResults(partialResults: Bundle?) {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            if (partial.isNotEmpty()) {
                                _partialTranscript.value = partial
                            }
                        }

                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    },
                )

                val languageTag = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    // EXTRA_LANGUAGE requires a BCP-47 String (e.g. "en-US"), never a Locale object
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800)
                }
                recognizer.startListening(intent)
            }.onFailure { err ->
                _isListening.value = false
                _amplitude.value = 0f
                diagnostics.error("VoiceController", "Failed to start SpeechRecognizer: ${err.message}")
                onError("Voice recognition failed to start: ${err.message ?: "unknown error"}")
            }
        }
    }

    /**
     * Plays an ultra-short, futuristic synthesized acoustic listening cue (0ms network, zero external assets)
     * on `USAGE_ASSISTANT` (unmuted assistant/media audio stream — never silently muted by DND system volume!).
     * Suspends briefly (~125ms for wake chime, ~65ms for tap cue) so the tone finishes cleanly BEFORE
     * the microphone recorder opens and never leaks into voice capture.
     */
    suspend fun playListeningCue(isWakeChime: Boolean = true) = withContext(Dispatchers.IO) {
        runCatching {
            val sampleRate = 24_000
            val pcm = synthesizeListeningCuePcm(sampleRate = sampleRate, isWakeChime = isWakeChime)
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(pcm.size * 2)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            try {
                track.write(pcm, 0, pcm.size)
                track.play()
                val durationMs = (pcm.size * 1000L / sampleRate) + 30L
                delay(durationMs)
            } finally {
                runCatching {
                    track.stop()
                    track.release()
                }
            }
        }
    }

    /**
     * Opens a live, silent, zero-beep continuous on-device SpeechRecognizer session backed by a
     * ParcelFileDescriptor PCM pipe (Android 13+ / API 33+).
     * Streams live 50ms audio frames straight into Google SODA (`AMBIENT_CONTINUOUS`) so "Hey FRIDAY"
     * is spotted directly from real-time partial results without brittle RMS threshold guesswork!
     */
    fun openStreamingWakeSession(
        onHypotheses: (List<String>, Boolean) -> Unit,
        onSessionClosed: (Int) -> Unit,
    ): StreamingWakePipe? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val hasOnDevice = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        if (!hasOnDevice) return null

        return runCatching {
            val pipe = ParcelFileDescriptor.createPipe()
            val readFd = pipe[0]
            val writeFd = pipe[1]
            val writeStream: OutputStream = ParcelFileDescriptor.AutoCloseOutputStream(writeFd)
            val closed = AtomicBoolean(false)
            var recognizerRef: SpeechRecognizer? = null

            fun notifyClosed(code: Int) {
                if (closed.compareAndSet(false, true)) {
                    runCatching { writeStream.close() }
                    runCatching { readFd.close() }
                    mainHandler.post {
                        runCatching {
                            recognizerRef?.cancel()
                            recognizerRef?.destroy()
                        }
                        recognizerRef = null
                    }
                    onSessionClosed(code)
                }
            }

            mainHandler.post {
                if (closed.get()) return@post
                runCatching {
                    val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
                    recognizerRef = recognizer
                    recognizer.setRecognitionListener(
                        object : RecognitionListener {
                            override fun onReadyForSpeech(params: Bundle?) {}
                            override fun onBeginningOfSpeech() {}
                            override fun onRmsChanged(rmsdB: Float) {}
                            override fun onBufferReceived(buffer: ByteArray?) {}
                            override fun onEndOfSpeech() {}
                            override fun onEvent(eventType: Int, params: Bundle?) {}

                            override fun onPartialResults(partialResults: Bundle?) {
                                if (closed.get()) return
                                val hyps = partialResults
                                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                    ?.map { it.trim() }
                                    ?.filter { it.isNotEmpty() }
                                    ?.distinct()
                                    .orEmpty()
                                if (hyps.isNotEmpty()) {
                                    onHypotheses(hyps, false)
                                }
                            }

                            override fun onResults(results: Bundle?) {
                                if (!closed.get()) {
                                    val hyps = results
                                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                        ?.map { it.trim() }
                                        ?.filter { it.isNotEmpty() }
                                        ?.distinct()
                                        .orEmpty()
                                    if (hyps.isNotEmpty()) {
                                        onHypotheses(hyps, true)
                                    }
                                }
                                notifyClosed(0)
                            }

                            override fun onError(error: Int) {
                                notifyClosed(error)
                            }
                        },
                    )

                    val languageTag = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 15_000)
                        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 12_000)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ)
                    }
                    recognizer.startListening(intent)
                }.onFailure { err ->
                    diagnostics.warn("VoiceController", "Streaming wake ASR failed to open: ${err.message}")
                    notifyClosed(-1)
                }
            }

            object : StreamingWakePipe {
                override val isClosed: Boolean
                    get() = closed.get()

                override fun writePcmBytes(bytes: ByteArray, length: Int): Boolean {
                    if (closed.get()) return false
                    return runCatching {
                        writeStream.write(bytes, 0, length)
                        true
                    }.getOrElse {
                        notifyClosed(-2)
                        false
                    }
                }

                override fun close() {
                    notifyClosed(0)
                }
            }
        }.getOrNull()
    }

    /**
     * Sub-second on-device/system PCM transcription for Owner Voice Lock on Android 13+ (API 33+).
     * Pipes the exact already-recorded, owner-verified 16 kHz mono PCM directly into Android's
     * SpeechRecognizer via RecognizerIntent.EXTRA_AUDIO_SOURCE — ZERO cloud audio upload and ZERO Gemini timeouts!
     */
    suspend fun transcribePcmLocally(
        pcm16k: ShortArray,
        timeoutMs: Long = 4500L,
    ): Result<String> = transcribePcmHypotheses(
        pcm16k = pcm16k,
        timeoutMs = timeoutMs,
        allowSystemFallback = true,
    ).map { hyps -> normalizeDomainTranscript(hyps.firstOrNull().orEmpty()) }

    /**
     * Returns up to 5 N-best on-device ASR hypotheses for wake-word matching and spoken commands.
     * Passing [allowSystemFallback] = false keeps wake-word scanning fast (~300ms) instead of wasting
     * an extra 450ms retrying a duplicate recognizer on background noise.
     */
    suspend fun transcribePcmHypotheses(
        pcm16k: ShortArray,
        timeoutMs: Long = 4500L,
        allowSystemFallback: Boolean = true,
    ): Result<List<String>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return Result.failure(UnsupportedOperationException("EXTRA_AUDIO_SOURCE requires Android 13+ (API 33)."))
        }
        if (pcm16k.size < 1600) {
            return Result.failure(IllegalArgumentException("Audio clip too short to transcribe."))
        }

        val hasOnDevice = runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        val hasSystem = isSpeechRecognitionAvailable
        if (!hasOnDevice && !hasSystem) {
            return Result.failure(IllegalStateException("No Android SpeechRecognizer service available."))
        }

        // Normalize softer VOICE_RECOGNITION PCM gain cleanly before piping into on-device ASR
        val normalizedPcm = normalizePcmForAsr(pcm16k)
        val pcmBytes = ByteArray(normalizedPcm.size * 2)
        for (i in normalizedPcm.indices) {
            val s = normalizedPcm[i].toInt()
            pcmBytes[i * 2] = (s and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }

        if (hasOnDevice) {
            val onDeviceRes = runPipeRecognition(pcmBytes, useOnDevice = true, timeoutMs = minOf(timeoutMs, 2800L))
            if (onDeviceRes.isSuccess && !onDeviceRes.getOrNull().isNullOrEmpty()) {
                return onDeviceRes
            }
            if (!allowSystemFallback || !hasSystem) return onDeviceRes
            diagnostics.info("VoiceController", "On-device PCM ASR didn't return text (${onDeviceRes.exceptionOrNull()?.message ?: "empty"}); trying system SpeechRecognizer pipe…")
        }

        return runPipeRecognition(pcmBytes, useOnDevice = false, timeoutMs = timeoutMs)
    }

    private suspend fun runPipeRecognition(
        pcmBytes: ByteArray,
        useOnDevice: Boolean,
        timeoutMs: Long,
    ): Result<List<String>> {
        val startMs = System.currentTimeMillis()
        val deferred = CompletableDeferred<Result<List<String>>>()
        var pipeRead: ParcelFileDescriptor? = null
        var pipeWrite: ParcelFileDescriptor? = null
        var localRecognizer: SpeechRecognizer? = null

        fun cleanup() {
            mainHandler.post {
                runCatching {
                    localRecognizer?.cancel()
                    localRecognizer?.destroy()
                }
                localRecognizer = null
            }
            runCatching { pipeRead?.close() }
            runCatching { pipeWrite?.close() }
        }

        mainHandler.post {
            runCatching {
                val pipe = ParcelFileDescriptor.createPipe()
                pipeRead = pipe[0]
                pipeWrite = pipe[1]

                val recognizer = if (useOnDevice) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context.applicationContext)
                } else {
                    SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                }
                localRecognizer = recognizer

                var latestPartial = ""
                recognizer.setRecognitionListener(
                    object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}

                        override fun onPartialResults(partialResults: Bundle?) {
                            val p = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                            if (p.isNotEmpty()) latestPartial = p
                        }

                        override fun onResults(results: Bundle?) {
                            val hyps = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.map { it.trim() }
                                ?.filter { it.isNotEmpty() }
                                ?.distinct()
                                .orEmpty()
                                .ifEmpty { listOfNotNull(latestPartial.takeIf { it.isNotEmpty() }) }
                            val best = hyps.firstOrNull().orEmpty()
                            val elapsed = System.currentTimeMillis() - startMs
                            diagnostics.info(
                                "VoiceController",
                                "Local PCM ASR (${if (useOnDevice) "on-device" else "system"}) finished in ${elapsed}ms -> \"${best.take(80)}\"${if (hyps.size > 1) " (+${hyps.size - 1} alt)" else ""}",
                            )
                            if (!deferred.isCompleted) {
                                deferred.complete(Result.success(hyps))
                            }
                        }

                        override fun onError(error: Int) {
                            val elapsed = System.currentTimeMillis() - startMs
                            if (latestPartial.length >= 2) {
                                diagnostics.info("VoiceController", "Local PCM ASR recovered partial in ${elapsed}ms after code=$error")
                                if (!deferred.isCompleted) deferred.complete(Result.success(listOf(latestPartial)))
                                return
                            }
                            diagnostics.warn("VoiceController", "Local PCM ASR (${if (useOnDevice) "on-device" else "system"}) error=$error after ${elapsed}ms (${mapSpeechError(error)})")
                            if (!deferred.isCompleted) {
                                deferred.complete(Result.failure(IllegalStateException(mapSpeechError(error))))
                            }
                        }
                    },
                )

                val languageTag = Locale.getDefault().toLanguageTag().ifBlank { "en-US" }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipeRead)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ)
                }

                val writeFd = pipeWrite
                scope.launch {
                    runCatching {
                        ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { os ->
                            // Prepend 250ms leading silence so SODA AGC/endpointer never clips opening "H"/"F" consonants
                            os.write(ByteArray(SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ * 2 * 25 / 100))
                            var off = 0
                            val step = 3200 // 100ms chunks
                            while (off < pcmBytes.size) {
                                val len = minOf(step, pcmBytes.size - off)
                                os.write(pcmBytes, off, len)
                                off += len
                            }
                            // Append 400ms trailing silence so endpointer commits the final word cleanly
                            os.write(ByteArray(SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ * 2 * 40 / 100))
                            os.flush()
                        }
                    }.onFailure { err ->
                        diagnostics.warn("VoiceController", "PCM pipe write closed: ${err.message}")
                    }
                }

                recognizer.startListening(intent)
            }.onFailure { err ->
                diagnostics.warn("VoiceController", "Local PCM ASR failed to start: ${err.message}")
                if (!deferred.isCompleted) deferred.complete(Result.failure(err))
            }
        }

        val outcome = withTimeoutOrNull(timeoutMs) { deferred.await() }
            ?: Result.failure(IllegalStateException("Local speech transcription timed out after ${timeoutMs}ms."))
        cleanup()
        return outcome
    }

    fun stopListening() {
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            _isListening.value = false
            _amplitude.value = 0f
        }
    }

    fun release() {
        stopSpeaking()
        mainHandler.post {
            runCatching { speechRecognizer?.destroy() }
            speechRecognizer = null
        }
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
        scope.cancel()
    }

    private fun startSpeakingAmplitudePulse() {
        speechPulseJob?.cancel()
        speechPulseJob = scope.launch {
            var tick = 0.0
            while (isActive && _isSpeaking.value) {
                val wave = (0.45 + 0.35 * sin(tick * 2.1) + 0.18 * sin(tick * 4.7)).toFloat()
                _amplitude.value = wave.coerceIn(0.15f, 0.95f)
                tick += 0.25
                delay(55)
            }
            _amplitude.value = 0f
        }
    }

    private fun stopSpeakingPulse() {
        _isSpeaking.value = false
        speechPulseJob?.cancel()
        speechPulseJob = null
        _amplitude.value = 0f
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required for voice input."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech recognition needs network connectivity on this device."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized. Try again closer to the mic."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy; wait a second and try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out before speech was detected."
        else -> "Speech recognition error (code $code)."
    }

    companion object {
        private val CODE_BLOCK_REGEX = Regex("""```[\s\S]*?```""")
        private val VALORANT_ASR_SLIP_REGEX = Regex(
            """(?i)\b(?:evaluate|valor\s+and|valerie|valiant|ballerina)\b(?=\s+(?:match|matches|game|games|esports|vct|patch|update|updates|score|scores|tournament|roster|news|stream|streams)\b)""",
        )

        /**
         * Repairs narrow, unambiguous on-device ASR slips in gaming domain contexts
         * (e.g. "Are there any evaluate matches today" -> "Are there any Valorant matches today").
         */
        internal fun normalizeDomainTranscript(raw: String): String =
            VALORANT_ASR_SLIP_REGEX.replace(raw.trim(), "Valorant")
        private val MARKDOWN_CHARS_REGEX = Regex("""[*_`#>\[\]]""")
        private val URL_REGEX = Regex("""https?://\S+""")
        private val WHITESPACE_REGEX = Regex("""\s+""")

        /**
         * Software gain normalizer strictly for ASR recognition copies (never modifies raw Owner Voiceprint PCM).
         * Gently boosts quiet/desk-distance VOICE_RECOGNITION speech up to 3.8x without clipping so SODA decodes crisply.
         */
        internal fun normalizePcmForAsr(pcm16k: ShortArray): ShortArray {
            if (pcm16k.isEmpty()) return pcm16k
            var maxAbs = 0
            for (s in pcm16k) {
                val a = kotlin.math.abs(s.toInt())
                if (a > maxAbs) maxAbs = a
            }
            if (maxAbs < 350 || maxAbs >= 16_000) return pcm16k
            val gain = (17_500.0 / maxAbs.toDouble()).coerceIn(1.0, 3.8)
            return ShortArray(pcm16k.size) { i ->
                (pcm16k[i] * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        /**
         * Generates a crisp, pleasant futuristic listening chime (16-bit mono PCM).
         * Wake chime: smooth 2-note rising harmonic D5 -> A5 (~125ms).
         * Tap cue: subtle single soft ping (~60ms).
         */
        internal fun synthesizeListeningCuePcm(sampleRate: Int = 24_000, isWakeChime: Boolean = true): ShortArray {
            if (!isWakeChime) {
                val len = (sampleRate * 60) / 1000
                return ShortArray(len) { i ->
                    val t = i.toDouble() / sampleRate
                    val env = sin(PI * i / len)
                    val tone = sin(2.0 * PI * 740.0 * t) * 0.75 + sin(2.0 * PI * 1480.0 * t) * 0.25
                    (tone * env * 9500.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }
            val note1Len = (sampleRate * 55) / 1000
            val note2Len = (sampleRate * 75) / 1000
            val total = note1Len + note2Len
            return ShortArray(total) { i ->
                val (localIdx, segLen, freq) = if (i < note1Len) {
                    Triple(i, note1Len, 587.33) // D5
                } else {
                    Triple(i - note1Len, note2Len, 880.0) // A5
                }
                val t = localIdx.toDouble() / sampleRate
                val env = sin(PI * localIdx / segLen)
                val tone = sin(2.0 * PI * freq * t) * 0.78 + sin(2.0 * PI * (freq * 2.0) * t) * 0.22
                (tone * env * 12_500.0).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
        }

        /**
         * Splits longer replies into a fast-starting opening chunk (~120-190 chars at a sentence boundary)
         * and the remaining body so neural TTS starts speaking quickly while prefetching the rest.
         */
        internal fun splitForFastStart(cleanText: String): Pair<String, String> {
            if (cleanText.length <= 190) return cleanText to ""
            val window = cleanText.substring(0, minOf(190, cleanText.length))
            val sentenceEnd = listOf(". ", "! ", "? ").map { window.lastIndexOf(it) }.maxOrNull() ?: -1
            val splitAt = when {
                sentenceEnd >= 60 -> sentenceEnd + 1
                else -> {
                    val spaceIdx = window.lastIndexOf(' ')
                    if (spaceIdx >= 95) spaceIdx else -1
                }
            }
            if (splitAt <= 0 || splitAt >= cleanText.length - 40) return cleanText to ""
            return cleanText.substring(0, splitAt).trim() to cleanText.substring(splitAt).trim()
        }

        fun sanitizeForSpeech(text: String): String = text
            .replace(CODE_BLOCK_REGEX, " code snippet ")
            .replace(MARKDOWN_CHARS_REGEX, "")
            .replace(URL_REGEX, "")
            .replace(WHITESPACE_REGEX, " ")
            .trim()
            .take(1200)
    }
}
