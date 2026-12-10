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

    @SuppressLint("MissingPermission")
    fun startListeningLoop(
        threshold: Float = WakeWordMatcher.DEFAULT_THRESHOLD,
        ownerSamplesProvider: () -> List<OwnerVoiceprintSample> = { emptyList() },
        requireOwnerVoice: () -> Boolean = { false },
        ownerThresholdProvider: () -> Float = { 0.80f },
        onSpeakerRejected: (SpeakerVerificationResult) -> Unit = {},
        onWakeWordDetected: (Float) -> Unit,
        onError: (String) -> Unit,
    ) {
        stopListeningLoop()
        val templates = profileStore.loadTemplates()
        if (templates.isEmpty()) {
            onError("Enroll at least one wake-word sample first in Settings -> Voice & Wake Word.")
            return
        }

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
                onError("Unable to open microphone for wake-word listener: ${it.message}")
                return@launch
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                onError("Wake-word AudioRecord could not initialize.")
                return@launch
            }

            val windowSamples = WakeWordMatcher.SAMPLE_RATE_HZ // 1.0s sliding burst window
            val chunk = ShortArray(1600) // 100ms
            val ring = ShortArray(windowSamples)
            var ringPos = 0
            var lastTriggerMs = 0L

            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(chunk, 0, chunk.size)
                    if (read <= 0) continue
                    for (i in 0 until read) {
                        ring[ringPos] = chunk[i]
                        ringPos = (ringPos + 1) % windowSamples
                    }
                    // Quick energy gate before full extraction
                    val chunkPeak = chunk.take(read).maxOfOrNull { abs(it.toInt()) } ?: 0
                    val now = System.currentTimeMillis()
                    if (chunkPeak > 1400 && now - lastTriggerMs > 3000L) {
                        val ordered = ShortArray(windowSamples) { idx -> ring[(ringPos + idx) % windowSamples] }
                        val sig = WakeWordMatcher.extractSignature(ordered)
                        val score = WakeWordMatcher.bestMatchScore(sig, templates)
                        if (score >= threshold) {
                            if (requireOwnerVoice()) {
                                val verification = SpeakerVoiceprintExtractor.verify(
                                    pcmSamples = ordered,
                                    enrolledSamples = ownerSamplesProvider(),
                                    threshold = ownerThresholdProvider(),
                                )
                                if (!verification.isOwner) {
                                    lastTriggerMs = now
                                    onSpeakerRejected(verification)
                                    continue
                                }
                            }
                            lastTriggerMs = now
                            onWakeWordDetected(score)
                        }
                    }
                }
            } catch (t: Throwable) {
                onError("Wake-word loop stopped: ${t.message}")
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
            }
        }
    }

    fun stopListeningLoop() {
        monitorJob?.cancel()
        monitorJob = null
    }
}
