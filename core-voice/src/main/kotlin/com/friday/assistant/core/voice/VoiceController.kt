package com.friday.assistant.core.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.friday.assistant.core.common.DiagnosticStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.sin

data class TtsVoiceOption(
    val name: String,
    val localeTag: String,
    val isNetwork: Boolean,
    val label: String,
)

/**
 * Capability-aware Android SpeechRecognizer + TextToSpeech controller.
 * Works across Android 8.0+ without hard-requiring Google Play Services; degrades gracefully when STT or TTS is absent.
 */
class VoiceController(
    private val context: Context,
    private val diagnostics: DiagnosticStore,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var speechPulseJob: Job? = null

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

    val isSpeechRecognitionAvailable: Boolean
        get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun initializeTts(preferredVoiceName: String = "", speechRate: Float = 1.04f, pitch: Float = 1.02f) {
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
                                diagnostics.warn("VoiceController", "TTS utterance error code=$errorCode")
                                stopSpeakingPulse()
                            }
                        },
                    )
                    diagnostics.info("VoiceController", "TTS ready (${_availableVoices.value.size} voices detected)")
                } else {
                    ttsReady = false
                    _ttsAvailable.value = false
                    diagnostics.warn("VoiceController", "TTS unavailable on device (status=$status); captions-only fallback active.")
                }
            }
        }.onFailure { err ->
            ttsReady = false
            _ttsAvailable.value = false
            diagnostics.error("VoiceController", "TTS init failed: ${err.message}")
        }
    }

    private fun refreshVoices() {
        val engine = tts ?: return
        val voices = runCatching { engine.voices.orEmpty() }.getOrDefault(emptySet())
        val options = voices
            .filter { it.locale?.language?.equals("en", ignoreCase = true) == true }
            .sortedWith(compareBy<Voice>({ !it.locale.toLanguageTag().startsWith("en-IE") && !it.locale.toLanguageTag().startsWith("en-GB") }, { it.isNetworkConnectionRequired }, { it.name }))
            .map { v ->
                TtsVoiceOption(
                    name = v.name,
                    localeTag = v.locale.toLanguageTag(),
                    isNetwork = v.isNetworkConnectionRequired,
                    label = "${v.locale.displayName} • ${v.name.takeLast(18)}${if (v.isNetworkConnectionRequired) " (cloud)" else " (local)"}",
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
            else -> pickDefaultFridayFemaleVoice(voices)
        }
        if (chosen != null) {
            engine.voice = chosen
        } else {
            engine.language = Locale.US
        }
    }

    private fun pickDefaultFridayFemaleVoice(voices: Set<Voice>): Voice? {
        val english = voices.filter { it.locale?.language?.equals("en", ignoreCase = true) == true }
        if (english.isEmpty()) return null
        val femaleHints = listOf("female", "sfg", "sfb", "iob", "gba", "gbb", "tpf", "iol", "samantha", "karen", "moira", "fiona", "victoria")
        // Prefer en-IE (classic FRIDAY Irish cadence) or en-GB / en-US female local voices if installed
        return english
            .sortedByDescending { v ->
                var score = 0
                val lower = v.name.lowercase()
                val tag = v.locale.toLanguageTag().lowercase()
                if (tag.startsWith("en-ie")) score += 40
                if (tag.startsWith("en-gb")) score += 25
                if (tag.startsWith("en-us")) score += 20
                if (femaleHints.any { lower.contains(it) }) score += 30
                if (!v.isNetworkConnectionRequired) score += 15
                if (v.quality >= Voice.QUALITY_HIGH) score += 10
                score
            }
            .firstOrNull()
    }

    fun speak(rawText: String) {
        val engine = tts ?: return
        if (!ttsReady) return
        val clean = sanitizeForSpeech(rawText)
        if (clean.isBlank()) return
        val utteranceId = "friday-${UUID.randomUUID()}"
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stopSpeaking() {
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

        // Barge-in: stop speaking immediately when user initiates voice capture
        stopSpeaking()

        mainHandler.post {
            runCatching {
                speechRecognizer?.destroy()
                val recognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
                speechRecognizer = recognizer
                _partialTranscript.value = ""
                _isListening.value = true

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
                            _isListening.value = false
                            _amplitude.value = 0f
                            val message = mapSpeechError(error)
                            diagnostics.warn("VoiceController", "SpeechRecognizer error=$error ($message)")
                            onError(message)
                        }

                        override fun onResults(results: Bundle?) {
                            _isListening.value = false
                            _amplitude.value = 0f
                            val best = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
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

                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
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

    fun stopListening() {
        mainHandler.post {
            runCatching { speechRecognizer?.stopListening() }
            _isListening.value = false
            _amplitude.value = 0f
        }
    }

    fun release() {
        stopSpeakingPulse()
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
        fun sanitizeForSpeech(text: String): String = text
            .replace(Regex("""```[\s\S]*?```"""), " code snippet ")
            .replace(Regex("""[*_`#>\[\]]"""), "")
            .replace(Regex("""https?://\S+"""), "link")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(1500)
    }
}
