package com.friday.assistant.core.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.ln1p
import kotlin.math.sqrt

@Serializable
data class WakeWordTemplate(
    val id: String,
    val phrase: String,
    val envelopeVector: List<Float>,
    val enrolledAtMs: Long = System.currentTimeMillis(),
)

/**
 * Pure-Kotlin acoustic feature extractor & cosine similarity matcher for on-device wake-word enrollment.
 * Operates strictly locally on 16kHz PCM audio—no voice samples ever leave the phone.
 */
object WakeWordMatcher {
    const val SAMPLE_RATE_HZ = 16_000
    const val FEATURE_BINS = 24
    const val DEFAULT_THRESHOLD = 0.84f

    /**
     * Extracts a compact 48-dim acoustic signature (24 normalized log-energy bins + 24 zero-crossing bins)
     * from a trimmed active speech segment.
     */
    fun extractSignature(pcmSamples: ShortArray): List<Float> {
        if (pcmSamples.isEmpty()) return emptyList()
        val trimmed = trimSilence(pcmSamples)
        if (trimmed.size < FEATURE_BINS * 8) return emptyList()

        val chunkSize = (trimmed.size / FEATURE_BINS).coerceAtLeast(1)
        val energies = FloatArray(FEATURE_BINS)
        val zcrs = FloatArray(FEATURE_BINS)

        for (bin in 0 until FEATURE_BINS) {
            val start = bin * chunkSize
            val end = if (bin == FEATURE_BINS - 1) trimmed.size else ((bin + 1) * chunkSize).coerceAtMost(trimmed.size)
            var sumSq = 0.0
            var crossings = 0
            for (i in start until end) {
                val norm = trimmed[i] / 32768.0
                sumSq += norm * norm
                if (i > start && ((trimmed[i] >= 0) != (trimmed[i - 1] >= 0))) {
                    crossings++
                }
            }
            val count = (end - start).coerceAtLeast(1)
            val rms = sqrt(sumSq / count)
            energies[bin] = ln1p(rms * 40.0).toFloat()
            zcrs[bin] = crossings.toFloat() / count.toFloat()
        }

        val combined = FloatArray(FEATURE_BINS * 2)
        for (i in 0 until FEATURE_BINS) {
            combined[i] = energies[i]
            combined[FEATURE_BINS + i] = zcrs[i] * 2.5f
        }
        return normalizeL2(combined).toList()
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom <= 1e-8) 0f else (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun bestMatchScore(candidate: List<Float>, templates: List<WakeWordTemplate>): Float =
        templates.maxOfOrNull { cosineSimilarity(candidate, it.envelopeVector) } ?: 0f

    fun isMatch(
        candidate: List<Float>,
        templates: List<WakeWordTemplate>,
        threshold: Float = DEFAULT_THRESHOLD,
    ): Boolean = templates.isNotEmpty() && bestMatchScore(candidate, templates) >= threshold

    /**
     * Checks whether a locally transcribed speech burst contains the wake phrase (e.g. "Hey FRIDAY",
     * "FRIDAY", "OK FRIDAY") and extracts any trailing one-breath command ("Hey FRIDAY, play Multo").
     * Iteratively strips repeated wake phrases ("Hey Friday hey Friday" -> empty trailing command -> opens active mic).
     */
    fun extractWakeCommand(
        transcript: String,
        wakePhrase: String = "hey friday",
    ): Pair<Boolean, String> {
        val clean = transcript.trim()
        if (clean.isEmpty()) return false to ""

        val phraseTokens = wakePhrase.lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .split(Regex("""\s+"""))
            .filter { it.isNotBlank() }
        val coreWord = phraseTokens.lastOrNull()?.takeIf { it.length >= 4 } ?: "friday"

        // Flexible wake matcher: handles natural accents & fast speech ("hey friday", "ok fry day", "hey frida")
        // while keeping standalone matches strict to "friday"/"fry day"/"fridays" so random words never false-trigger.
        val wakeRegex = if (coreWord == "friday") {
            Regex("""(?i)\b(?:(?:hey|ok|okay|hi|yo|hello|a)\s+(?:friday|fry\s*day|fridays|frida|freiday|fraiday)|(?:friday|fry\s*day|fridays))\b[\s,.:;!\-]*""")
        } else {
            Regex("""(?i)\b(?:(?:hey|ok|okay|hi)\s+)?${Regex.escape(coreWord)}\b[\s,.:;!\-]*""")
        }

        val match = wakeRegex.find(clean) ?: return false to ""
        var after = clean.substring(match.range.last + 1).trim()

        // Strip repeated wake phrases ("Hey Friday hey Friday") or bare filler greetings ("Hey Friday, hey")
        val leadingWakeRegex = Regex("""(?i)^${wakeRegex.pattern}""")
        var guard = 0
        while (after.isNotEmpty() && guard < 4) {
            val stripped = leadingWakeRegex.replace(after, "").trim()
            if (stripped == after) break
            after = stripped
            guard++
        }
        val bareFiller = Regex("""(?i)^(?:hey|hi|hello|yo|ok|okay|um|uh|ah|please)[\s,.:;!\-]*$""")
        if (bareFiller.matches(after)) {
            after = ""
        }
        return true to after
    }

    /**
     * Scans all N-best speech recognition hypotheses so minor first-hypothesis misrecognitions
     * ("Hey fried" vs hypothesis #2 "Hey Friday") still trigger reliably.
     */
    fun extractWakeCommandFromHypotheses(
        hypotheses: List<String>,
        wakePhrase: String = "hey friday",
    ): Pair<Boolean, String> {
        var matchedEmpty = false
        for (h in hypotheses) {
            val (found, cmd) = extractWakeCommand(h, wakePhrase)
            if (found) {
                if (cmd.isNotBlank()) return true to cmd
                matchedEmpty = true
            }
        }
        return matchedEmpty to ""
    }

    private fun trimSilence(samples: ShortArray): ShortArray {
        val peak = samples.maxOfOrNull { abs(it.toInt()) } ?: 0
        if (peak < 350) return ShortArray(0)
        val gate = (peak * 0.12).toInt().coerceAtLeast(200)
        var start = 0
        while (start < samples.size && abs(samples[start].toInt()) < gate) start++
        var end = samples.size - 1
        while (end > start && abs(samples[end].toInt()) < gate) end--
        return if (end <= start) ShortArray(0) else samples.copyOfRange(start, end + 1)
    }

    private fun normalizeL2(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return vec
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }
}

class WakeWordProfileStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("friday_wakeword_profiles", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadTemplates(): List<WakeWordTemplate> {
        val raw = prefs.getString("templates_json", null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<WakeWordTemplate>>(raw) }.getOrDefault(emptyList())
    }

    fun saveTemplate(template: WakeWordTemplate) {
        val updated = (loadTemplates() + template).takeLast(5)
        prefs.edit().putString("templates_json", json.encodeToString(updated)).apply()
    }

    fun clearTemplates() {
        prefs.edit().remove("templates_json").apply()
    }
}

/**
 * Foreground-only on-device wake-word recorder & detector.
 * Caller must verify RECORD_AUDIO permission before calling [recordEnrollmentSample] or [startListeningLoop].
 */
class WakeWordEngine(
    private val profileStore: WakeWordProfileStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    @SuppressLint("MissingPermission")
    fun recordEnrollmentSample(
        phrase: String,
        durationMs: Long = 1600L,
        onComplete: (Result<WakeWordTemplate>) -> Unit,
    ) {
        scope.launch {
            val sampleCount = ((WakeWordMatcher.SAMPLE_RATE_HZ * durationMs) / 1000L).toInt()
            val minBuf = AudioRecord.getMinBufferSize(
                WakeWordMatcher.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)

            val result = runCatching {
                val recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    WakeWordMatcher.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder.release()
                    throw IllegalStateException("AudioRecord failed to initialize on this device.")
                }
                val buffer = ShortArray(sampleCount)
                var offset = 0
                try {
                    recorder.startRecording()
                    while (offset < sampleCount && isActive) {
                        val read = recorder.read(buffer, offset, (sampleCount - offset).coerceAtMost(1024))
                        if (read <= 0) break
                        offset += read
                    }
                } finally {
                    runCatching { recorder.stop() }
                    recorder.release()
                }
                val signature = WakeWordMatcher.extractSignature(buffer.copyOf(offset))
                if (signature.isEmpty()) {
                    throw IllegalStateException("Speech sample was too quiet. Speak '$phrase' clearly near the mic.")
                }
                val template = WakeWordTemplate(
                    id = "ww-${System.currentTimeMillis()}",
                    phrase = phrase,
                    envelopeVector = signature,
                )
                profileStore.saveTemplate(template)
                template
            }
            onComplete(result)
        }
    }

    @Volatile
    private var listeningActive = false

    private val _isListeningForWakeWord = MutableStateFlow(false)
    val isListeningForWakeWord: StateFlow<Boolean> = _isListeningForWakeWord.asStateFlow()

    val isRunning: Boolean
        get() = listeningActive && monitorJob?.isActive == true

    @SuppressLint("MissingPermission")
    fun startListeningLoop(
        wakePhrase: String = "hey friday",
        threshold: Float = 0.76f,
        ownerSamplesProvider: () -> List<OwnerVoiceprintSample> = { emptyList() },
        requireOwnerVoice: () -> Boolean = { false },
        ownerThresholdProvider: () -> Float = { 0.76f },
        phraseTranscriber: (suspend (ShortArray) -> String?)? = null,
        phraseHypothesesTranscriber: (suspend (ShortArray) -> List<String>)? = null,
        onSpeakerRejected: (SpeakerVerificationResult) -> Unit = {},
        onWakeWordDetected: (Float, String) -> Unit,
        onError: (String) -> Unit,
    ) {
        stopListeningLoop()
        val hasPhraseAsr = phraseHypothesesTranscriber != null || phraseTranscriber != null
        val templates = profileStore.loadTemplates()
        if (!hasPhraseAsr && templates.isEmpty()) {
            onError("Enroll at least one wake-word sample first in Settings -> Wake Word.")
            return
        }

        listeningActive = true
        monitorJob = scope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                WakeWordMatcher.SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(4096)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    WakeWordMatcher.SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            }.getOrElse {
                listeningActive = false
                _isListeningForWakeWord.value = false
                onError("Unable to open microphone for wake-word listener: ${it.message}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                listeningActive = false
                _isListeningForWakeWord.value = false
                onError("Wake-word AudioRecord could not initialize.")
                return@launch
            }

            // 2.6s ring buffer captures the ENTIRE "Hey FRIDAY" phrase (or short one-breath command)
            // instead of firing mid-syllable on a clipped 0.3s "Hey" fragment.
            val sampleRate = WakeWordMatcher.SAMPLE_RATE_HZ
            val ringSize = (sampleRate * 26) / 10 // 2.6s = 41,600 samples
            val chunk = ShortArray(800) // 50ms chunks
            val ring = ShortArray(ringSize)
            var ringPos = 0

            var noiseFloorRms = 0.008f
            var calibSum = 0.0
            var calibCount = 0
            var inBurst = false
            var burstStartMs = 0L
            var lastVoicedMs = 0L
            var voicedChunksInBurst = 0
            var lastTriggerMs = 0L
            var detectedResult: Pair<Float, String>? = null

            try {
                recorder.startRecording()
                _isListeningForWakeWord.value = true
                while (isActive && listeningActive) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) continue

                    var sumSq = 0.0
                    var peak = 0
                    for (i in 0 until read) {
                        val s = chunk[i]
                        ring[ringPos] = s
                        ringPos = (ringPos + 1) % ringSize
                        val a = abs(s.toInt())
                        if (a > peak) peak = a
                        val n = s / 32768.0
                        sumSq += n * n
                    }
                    val rms = sqrt(sumSq / read).toFloat()

                    // Quick 200ms ambient noise-floor calibration (4 chunks)
                    if (calibCount < 4) {
                        if (rms < 0.06f) {
                            calibSum += rms
                            calibCount++
                            noiseFloorRms = (calibSum / calibCount).toFloat().coerceIn(0.004f, 0.028f)
                        }
                        continue
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastTriggerMs < 1800L) continue

                    val startGate = maxOf(0.018f, noiseFloorRms * 2.15f)
                    val holdGate = maxOf(0.013f, noiseFloorRms * 1.45f)
                    val chunkVoiced = if (!inBurst) {
                        rms >= startGate || (peak > 1150 && rms >= holdGate)
                    } else {
                        rms >= holdGate
                    }

                    if (chunkVoiced) {
                        if (!inBurst) {
                            inBurst = true
                            burstStartMs = now
                            voicedChunksInBurst = 1
                        } else {
                            voicedChunksInBurst++
                        }
                        lastVoicedMs = now
                    } else if (!inBurst) {
                        // Track ambient floor smoothly so transient noise never locks the threshold high
                        val clampedRms = rms.coerceAtMost(0.028f)
                        noiseFloorRms = if (clampedRms < noiseFloorRms) {
                            (noiseFloorRms * 0.85f + clampedRms * 0.15f).coerceIn(0.004f, 0.028f)
                        } else {
                            (noiseFloorRms * 0.97f + clampedRms * 0.03f).coerceIn(0.004f, 0.028f)
                        }
                    }

                    // Wait for the spoken wake phrase to finish (300ms settle or 2.2s max burst)
                    val burstFinished = inBurst && (
                        (now - lastVoicedMs >= 300L) ||
                            (now - burstStartMs >= 2200L)
                        )
                    if (!burstFinished) continue

                    val hadEnoughSpeech = voicedChunksInBurst >= 3 // >= 150ms voiced
                    inBurst = false
                    voicedChunksInBurst = 0
                    if (!hadEnoughSpeech) continue

                    // Extract the cleanly completed burst from the ring buffer
                    val burstMs = (now - burstStartMs + 320L).coerceIn(900L, 2600L)
                    val extractLen = ((sampleRate * burstMs) / 1000L).toInt().coerceAtMost(ringSize)
                    val ordered = ShortArray(extractLen) { idx ->
                        val srcIdx = (ringPos - extractLen + idx + ringSize) % ringSize
                        ring[srcIdx]
                    }
                    val trimmed = SpeakerVoiceprintExtractor.trimSilence16k(ordered, maxSeconds = 3)
                    if (trimmed.size < 2800) continue

                    var matched = false
                    var matchScore = 0f
                    var trailingCommand = ""

                    // Primary on Android 13+: On-device N-best phrase recognition (requires actually hearing "friday" —
                    // checks all hypotheses for consistent pickup while never false-triggering on knocks/taps!)
                    if (hasPhraseAsr) {
                        val hypotheses = runCatching {
                            when {
                                phraseHypothesesTranscriber != null -> phraseHypothesesTranscriber(trimmed)
                                phraseTranscriber != null -> listOfNotNull(phraseTranscriber(trimmed)?.takeIf { it.isNotBlank() })
                                else -> emptyList()
                            }
                        }.getOrDefault(emptyList())
                        if (hypotheses.isNotEmpty()) {
                            val (found, afterCmd) = WakeWordMatcher.extractWakeCommandFromHypotheses(hypotheses, wakePhrase)
                            if (found) {
                                matched = true
                                matchScore = 0.95f
                                trailingCommand = afterCmd
                            }
                        }
                    } else if (templates.isNotEmpty()) {
                        // Offline Android 8-12 fallback: Acoustic template contour matcher
                        val sig = WakeWordMatcher.extractSignature(trimmed)
                        val score = WakeWordMatcher.bestMatchScore(sig, templates)
                        if (score >= threshold) {
                            matched = true
                            matchScore = score
                        }
                    }

                    if (!matched) continue

                    // Owner Voice Lock check with calibrated short-phrase tolerance
                    if (requireOwnerVoice()) {
                        val ownerSamples = ownerSamplesProvider()
                        if (ownerSamples.isNotEmpty()) {
                            val baseThreshold = ownerThresholdProvider()
                            val effectiveThreshold = if (trailingCommand.isNotBlank()) {
                                (baseThreshold - 0.10f).coerceIn(0.60f, 0.72f)
                            } else {
                                (baseThreshold - 0.26f).coerceIn(0.46f, 0.60f)
                            }
                            val verification = SpeakerVoiceprintExtractor.verify(
                                pcmSamples = trimmed,
                                enrolledSamples = ownerSamples,
                                threshold = effectiveThreshold,
                            )
                            if (!verification.isOwner) {
                                lastTriggerMs = now
                                onSpeakerRejected(verification)
                                continue
                            }
                        }
                    }

                    lastTriggerMs = now
                    listeningActive = false
                    detectedResult = matchScore to trailingCommand
                    break
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                // Cleanly stopped
            } catch (t: Throwable) {
                if (listeningActive) {
                    onError("Wake-word loop stopped: ${t.message}")
                }
            } finally {
                listeningActive = false
                _isListeningForWakeWord.value = false
                runCatching { recorder.stop() }
                recorder.release()
            }

            // CRITICAL: Fire detection callback ONLY AFTER AudioRecord is 100% stopped and released
            // so the active voice-command recorder never hits Android mic contention!
            detectedResult?.let { (score, trailingCommand) ->
                onWakeWordDetected(score, trailingCommand)
            }
        }
    }

    fun stopListeningLoop() {
        listeningActive = false
        _isListeningForWakeWord.value = false
        monitorJob?.cancel()
        monitorJob = null
    }
}
