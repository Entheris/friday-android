package com.friday.assistant.core.voice

import android.content.Context
import com.friday.assistant.core.memory.CryptoEngine
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable
data class OwnerVoiceprintSample(
    val id: String,
    val promptLabel: String,
    val embedding: List<Float>,
    val meanPitchHz: Float,
    val voicedFrameCount: Int,
    val enrolledAtMs: Long = System.currentTimeMillis(),
)

data class SpeakerVerificationResult(
    val isOwner: Boolean,
    val similarityScore: Float,
    val threshold: Float,
    val estimatedPitchHz: Float,
    val voicedFrames: Int,
    val reason: String,
)

/**
 * Pure-Kotlin on-device acoustic speaker verification using:
 * - Pre-emphasis + Hamming windowed 512-pt Radix-2 FFT
 * - 26-band Mel filterbank + DCT-II -> 12 MFCC means + 12 MFCC std devs (c1..c12; loudness c0 excluded)
 * - Autocorrelation pitch estimation (F0 in 75..400 Hz) + spectral centroid statistics
 *
 * All audio processing runs strictly on-device. No voice enrollment audio ever leaves the phone.
 * Note: Acoustic speaker verification blocks casual other speakers, but is NOT a cryptographic/anti-replay biometric.
 */
object SpeakerVoiceprintExtractor {
    const val SAMPLE_RATE_HZ = 16_000
    private const val FRAME_SIZE = 512
    private const val FRAME_HOP = 256
    private const val NUM_MEL_FILTERS = 26
    private const val NUM_MFCC = 13 // keep c1..c12 (12 coeffs)
    private const val MIN_VOICED_FRAMES = 10

    private val hammingWindow = FloatArray(FRAME_SIZE) { i ->
        (0.54 - 0.46 * cos(2.0 * PI * i / (FRAME_SIZE - 1))).toFloat()
    }

    private val melFilterBank: Array<FloatArray> by lazy { buildMelFilterBank() }

    data class ExtractedVoiceprint(
        val embedding: List<Float>,
        val meanPitchHz: Float,
        val voicedFrames: Int,
    )

    fun extract(pcmSamples: ShortArray): ExtractedVoiceprint? {
        if (pcmSamples.size < FRAME_SIZE * 4) return null

        // Convert to normalized float + pre-emphasis (boosts vocal tract formants)
        val signal = FloatArray(pcmSamples.size)
        var prev = 0f
        for (i in pcmSamples.indices) {
            val s = pcmSamples[i] / 32768f
            signal[i] = s - 0.97f * prev
            prev = s
        }

        // Compute frame RMS energies for adaptive VAD
        val frameStarts = mutableListOf<Int>()
        val frameRms = mutableListOf<Float>()
        var pos = 0
        while (pos + FRAME_SIZE <= signal.size) {
            var sumSq = 0.0
            for (i in 0 until FRAME_SIZE) {
                val raw = pcmSamples[pos + i] / 32768.0
                sumSq += raw * raw
            }
            frameStarts.add(pos)
            frameRms.add(sqrt(sumSq / FRAME_SIZE).toFloat())
            pos += FRAME_HOP
        }

        if (frameRms.isEmpty()) return null
        // Use 95th-percentile RMS (immune to single finger-tap or plosive spikes that previously
        // inflated maxRms and wiped out real voiced frames on handheld phone mics).
        val sortedRms = frameRms.sorted()
        val p95Rms = sortedRms[((sortedRms.size - 1) * 0.95).toInt().coerceIn(0, sortedRms.lastIndex)]
        if (p95Rms < 0.0080f) return null // Too quiet / pure room silence

        val energyGate = maxOf(0.0062f, p95Rms * 0.14f)
        val mfccFrames = mutableListOf<FloatArray>()
        val pitchSamples = mutableListOf<Float>()
        val centroidSamples = mutableListOf<Float>()

        val real = FloatArray(FRAME_SIZE)
        val imag = FloatArray(FRAME_SIZE)
        val rawFrame = FloatArray(FRAME_SIZE)

        for (idx in frameStarts.indices) {
            if (frameRms[idx] < energyGate) continue
            val start = frameStarts[idx]

            // Estimate pitch F0 on un-preemphasized raw frame
            for (i in 0 until FRAME_SIZE) {
                rawFrame[i] = pcmSamples[start + i] / 32768f
            }
            estimatePitchHz(rawFrame)?.let { pitchSamples.add(it) }

            // Windowed FFT for spectral centroid + Mel MFCCs
            for (i in 0 until FRAME_SIZE) {
                real[i] = signal[start + i] * hammingWindow[i]
                imag[i] = 0f
            }
            fftInPlace(real, imag)

            val halfN = FRAME_SIZE / 2 + 1
            val power = FloatArray(halfN)
            var weightedFreq = 0.0
            var totalMag = 0.0
            val binHz = SAMPLE_RATE_HZ.toDouble() / FRAME_SIZE

            for (k in 0 until halfN) {
                val p = real[k] * real[k] + imag[k] * imag[k]
                power[k] = p
                val mag = sqrt(p.toDouble())
                weightedFreq += mag * (k * binHz)
                totalMag += mag
            }
            if (totalMag > 1e-6) {
                centroidSamples.add((weightedFreq / totalMag).toFloat())
            }

            // Apply 26 Mel triangular filters -> log energy
            val logMel = FloatArray(NUM_MEL_FILTERS)
            for (m in 0 until NUM_MEL_FILTERS) {
                var e = 0.0
                val weights = melFilterBank[m]
                for (k in 0 until halfN) {
                    e += power[k] * weights[k]
                }
                logMel[m] = ln(e + 1e-8).toFloat()
            }

            // DCT-II -> MFCC c1..c12 (exclude c0 so loudness changes don't break matching)
            val mfcc = FloatArray(NUM_MFCC - 1)
            for (c in 1 until NUM_MFCC) {
                var sum = 0.0
                for (m in 0 until NUM_MEL_FILTERS) {
                    sum += logMel[m] * cos(PI * c * (m + 0.5) / NUM_MEL_FILTERS)
                }
                mfcc[c - 1] = sum.toFloat()
            }
            mfccFrames.add(mfcc)
        }

        if (mfccFrames.size < MIN_VOICED_FRAMES) return null

        // Cepstral Mean & Std pooling across voiced frames
        val dims = NUM_MFCC - 1 // 12
        val means = FloatArray(dims)
        val stds = FloatArray(dims)
        for (f in mfccFrames) {
            for (d in 0 until dims) means[d] += f[d]
        }
        for (d in 0 until dims) means[d] /= mfccFrames.size
        for (f in mfccFrames) {
            for (d in 0 until dims) {
                val diff = f[d] - means[d]
                stds[d] += diff * diff
            }
        }
        for (d in 0 until dims) stds[d] = sqrt(stds[d] / mfccFrames.size)

        // Median pitch resists single-frame octave-doubling outliers while staying 100% compatible with
        // already-enrolled voiceprints.
        val meanPitch = if (pitchSamples.isNotEmpty()) {
            val sp = pitchSamples.sorted()
            sp[sp.size / 2]
        } else {
            0f
        }
        val stdPitch = if (pitchSamples.size > 1) {
            sqrt(pitchSamples.map { (it - meanPitch) * (it - meanPitch) }.average()).toFloat()
        } else {
            0f
        }
        val meanCentroid = if (centroidSamples.isNotEmpty()) centroidSamples.average().toFloat() else 0f
        val stdCentroid = if (centroidSamples.size > 1) {
            sqrt(centroidSamples.map { (it - meanCentroid) * (it - meanCentroid) }.average()).toFloat()
        } else {
            0f
        }

        // Pack 28-dim voiceprint vector with balanced acoustic scaling
        val vec = FloatArray(dims * 2 + 4)
        for (d in 0 until dims) {
            vec[d] = means[d]
            vec[dims + d] = stds[d] * 0.55f
        }
        vec[dims * 2] = (meanPitch / 250f) * 3.5f
        vec[dims * 2 + 1] = (stdPitch / 100f) * 1.2f
        vec[dims * 2 + 2] = (meanCentroid / 2500f) * 2.5f
        vec[dims * 2 + 3] = (stdCentroid / 1200f) * 1.0f

        return ExtractedVoiceprint(
            embedding = normalizeL2(vec).toList(),
            meanPitchHz = meanPitch,
            voicedFrames = mfccFrames.size,
        )
    }

    fun verify(
        pcmSamples: ShortArray,
        enrolledSamples: List<OwnerVoiceprintSample>,
        threshold: Float,
    ): SpeakerVerificationResult {
        if (enrolledSamples.isEmpty()) {
            return SpeakerVerificationResult(
                isOwner = false,
                similarityScore = 0f,
                threshold = threshold,
                estimatedPitchHz = 0f,
                voicedFrames = 0,
                reason = "No owner voiceprint enrolled yet. Enroll 3 samples in Settings -> Owner Voice Lock.",
            )
        }

        val extracted = extract(pcmSamples)
            ?: return SpeakerVerificationResult(
                isOwner = false,
                similarityScore = 0f,
                threshold = threshold,
                estimatedPitchHz = 0f,
                voicedFrames = 0,
                reason = "Voice sample was too short or too quiet to verify. Speak clearly near the mic.",
            )

        val dim = extracted.embedding.size
        val validTemplates = enrolledSamples.filter { it.embedding.size == dim }
        if (validTemplates.isEmpty()) {
            return SpeakerVerificationResult(
                isOwner = false,
                similarityScore = 0f,
                threshold = threshold,
                estimatedPitchHz = extracted.meanPitchHz,
                voicedFrames = extracted.voicedFrames,
                reason = "Stored voiceprint format mismatch; please re-enroll your voice.",
            )
        }

        // Centroid embedding of enrolled owner samples (full 28-dim + content-invariant 14-dim core timbre)
        val centroid = FloatArray(dim)
        for (sample in validTemplates) {
            for (i in 0 until dim) centroid[i] += sample.embedding[i]
        }
        val normalizedCentroid = normalizeL2(centroid).toList()

        val fullCentroidSim = cosineSimilarity(extracted.embedding, normalizedCentroid)
        val fullBestSampleSim = validTemplates.maxOf { cosineSimilarity(extracted.embedding, it.embedding) }
        val fullSim = (0.55f * fullCentroidSim + 0.45f * fullBestSampleSim).coerceIn(-1f, 1f)

        // Content-invariant Core Vocal-Tract Signature: MFCC means (0..11) + median pitch F0 (24) + mean spectral centroid (26).
        // Unlike MFCC/pitch std devs (which vary widely between flat statements and short questions), these 14 dims capture
        // the speaker's stable vocal-tract anatomy across completely different spoken words and sentences!
        var combined = if (dim >= 27) {
            val candCore = extractCoreTimbreSlice(extracted.embedding)
            val templateCores = validTemplates.map { extractCoreTimbreSlice(it.embedding) }
            val coreCentroidRaw = FloatArray(candCore.size)
            for (tc in templateCores) {
                for (i in tc.indices) coreCentroidRaw[i] += tc[i]
            }
            val coreCentroid = normalizeL2(coreCentroidRaw).toList()
            val coreCentroidSim = cosineSimilarity(candCore, coreCentroid)
            val coreBestSim = templateCores.maxOf { cosineSimilarity(candCore, it) }
            val timbreSim = (0.55f * coreCentroidSim + 0.45f * coreBestSim).coerceIn(-1f, 1f)
            (0.65f * timbreSim + 0.35f * fullSim).coerceIn(0f, 1f)
        } else {
            fullSim.coerceIn(0f, 1f)
        }

        // Pitch anatomy check: reward tight F0 consistency with owner, firmly penalize noticeably different speakers (>28% diff)
        val ownerPitches = validTemplates.map { it.meanPitchHz }.filter { it > 65f }
        if (extracted.meanPitchHz > 65f && ownerPitches.isNotEmpty()) {
            val sortedPitches = ownerPitches.sorted()
            val ownerMedianPitch = sortedPitches[sortedPitches.size / 2]
            val pitchRatioDiff = abs(extracted.meanPitchHz - ownerMedianPitch) / ownerMedianPitch
            if (pitchRatioDiff <= 0.16f && combined >= 0.62f) {
                combined = (combined + 0.025f).coerceAtMost(0.99f)
            } else if (pitchRatioDiff > 0.28f) {
                val penalty = ((pitchRatioDiff - 0.28f) * 0.55f).coerceAtMost(0.35f)
                combined = (combined - penalty).coerceAtLeast(0f)
            }
        }

        val matched = combined >= threshold
        val pct = (combined * 100f).toInt().coerceIn(0, 100)
        val reqPct = (threshold * 100f).toInt().coerceIn(0, 100)
        val pitchInfo = if (extracted.meanPitchHz > 65f) " · ${extracted.meanPitchHz.toInt()} Hz" else ""
        val reason = if (matched) {
            "Owner verified ($pct% match$pitchInfo)."
        } else {
            "Voice rejected — not recognized as owner ($pct% match, need $reqPct%$pitchInfo)."
        }

        return SpeakerVerificationResult(
            isOwner = matched,
            similarityScore = combined,
            threshold = threshold,
            estimatedPitchHz = extracted.meanPitchHz,
            voicedFrames = extracted.voicedFrames,
            reason = reason,
        )
    }

    /**
     * Extracts L2-normalized content-invariant vocal-tract timbre dimensions (12 MFCC means + median F0 + mean centroid)
     * from a 28-dim embedding, keeping 100% compatibility with already-enrolled owner voiceprints.
     */
    private fun extractCoreTimbreSlice(embedding: List<Float>): List<Float> {
        val core = FloatArray(14)
        for (i in 0 until 12) core[i] = embedding[i]
        core[12] = embedding[24]
        core[13] = embedding[26]
        return normalizeL2(core).toList()
    }

    /**
     * Trims leading & trailing silence/ambient hum around actual speech (retaining ~220ms padding),
     * keeping native 16 kHz PCM ready for Android 13+ on-device SpeechRecognizer EXTRA_AUDIO_SOURCE.
     */
    fun trimSilence16k(pcm16k: ShortArray, maxSeconds: Int = 7): ShortArray {
        if (pcm16k.size < FRAME_SIZE * 2) return pcm16k

        val frameCount = (pcm16k.size - FRAME_SIZE) / FRAME_HOP + 1
        val rmsValues = FloatArray(frameCount)
        for (f in 0 until frameCount) {
            val start = f * FRAME_HOP
            var sumSq = 0.0
            for (i in 0 until FRAME_SIZE) {
                val raw = pcm16k[start + i] / 32768.0
                sumSq += raw * raw
            }
            rmsValues[f] = sqrt(sumSq / FRAME_SIZE).toFloat()
        }

        val sorted = rmsValues.sorted()
        val p20 = sorted[((sorted.size - 1) * 0.20).toInt().coerceIn(0, sorted.lastIndex)]
        val p95 = sorted[((sorted.size - 1) * 0.95).toInt().coerceIn(0, sorted.lastIndex)]
        val gate = maxOf(0.0075f, p20 * 1.85f, p95 * 0.14f)

        // Require 3 consecutive voiced frames (~48ms) so an isolated click/tap spike at the edge
        // doesn't prevent leading/trailing silence from being trimmed cleanly.
        var firstVoiced = -1
        var lastVoiced = -1
        var run = 0
        for (f in 0 until frameCount) {
            if (rmsValues[f] >= gate) {
                run++
                if (run >= 3) {
                    if (firstVoiced < 0) firstVoiced = f - 2
                    lastVoiced = f
                }
            } else {
                run = 0
            }
        }

        val padSamples = (SAMPLE_RATE_HZ * 300L / 1000L).toInt()
        val sliceStart = if (firstVoiced >= 0) {
            (firstVoiced * FRAME_HOP - padSamples).coerceAtLeast(0)
        } else {
            0
        }
        val maxSamples = SAMPLE_RATE_HZ * maxSeconds.coerceIn(2, 20)
        val rawEnd = if (lastVoiced >= 0) {
            (lastVoiced * FRAME_HOP + FRAME_SIZE + padSamples).coerceAtMost(pcm16k.size)
        } else {
            pcm16k.size
        }
        val sliceEnd = rawEnd.coerceAtMost(sliceStart + maxSamples)
        return if (sliceEnd > sliceStart + FRAME_SIZE) {
            pcm16k.copyOfRange(sliceStart, sliceEnd)
        } else {
            pcm16k.copyOf(minOf(pcm16k.size, maxSamples))
        }
    }

    /**
     * Trims leading/trailing silence and 2x low-pass downsamples 16 kHz PCM -> 8 kHz mono PCM
     * for compact cloud ASR fallback WAVs (~75-85% smaller).
     */
    fun trimAndDownsampleForAsr(pcm16k: ShortArray): Pair<ShortArray, Int> {
        val trimmed = trimSilence16k(pcm16k, maxSeconds = 6)
        if (trimmed.size < FRAME_SIZE * 2) return trimmed to SAMPLE_RATE_HZ

        val outLen = (trimmed.size / 2).coerceAtLeast(1)
        val downsampled = ShortArray(outLen)
        for (i in 0 until outLen) {
            val idx = i * 2
            val avg = (trimmed[idx].toInt() + trimmed[idx + 1].toInt()) / 2
            downsampled[i] = avg.toShort()
        }
        return downsampled to (SAMPLE_RATE_HZ / 2)
    }

    /** Encode mono 16-bit PCM into a standard RIFF WAV byte array (RAM only). */
    fun encodePcmToWav(pcmSamples: ShortArray, sampleRateHz: Int = SAMPLE_RATE_HZ): ByteArray {
        val dataBytes = pcmSamples.size * 2
        val totalSize = 36 + dataBytes
        val out = ByteArrayOutputStream(44 + dataBytes)
        fun writeAscii(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        fun writeIntLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF)
            out.write((v shr 24) and 0xFF)
        }
        fun writeShortLE(v: Int) {
            out.write(v and 0xFF)
            out.write((v shr 8) and 0xFF)
        }

        writeAscii("RIFF")
        writeIntLE(totalSize)
        writeAscii("WAVE")
        writeAscii("fmt ")
        writeIntLE(16) // PCM chunk size
        writeShortLE(1) // PCM format
        writeShortLE(1) // Mono
        writeIntLE(sampleRateHz)
        writeIntLE(sampleRateHz * 2) // Byte rate
        writeShortLE(2) // Block align
        writeShortLE(16) // Bits per sample
        writeAscii("data")
        writeIntLE(dataBytes)
        for (s in pcmSamples) {
            writeShortLE(s.toInt())
        }
        return out.toByteArray()
    }

    private fun estimatePitchHz(frame: FloatArray): Float? {
        // Autocorrelation over human pitch range 75 Hz .. 400 Hz
        val minLag = SAMPLE_RATE_HZ / 400 // 40
        val maxLag = (SAMPLE_RATE_HZ / 75).coerceAtMost(frame.size - 1) // 213
        var zeroLagEnergy = 0.0
        for (v in frame) zeroLagEnergy += v * v
        if (zeroLagEnergy < 1e-4) return null

        var bestLag = -1
        var bestCorr = 0.0
        for (lag in minLag..maxLag) {
            var corr = 0.0
            val limit = frame.size - lag
            for (i in 0 until limit) {
                corr += frame[i] * frame[i + lag]
            }
            val normCorr = corr / zeroLagEnergy
            if (normCorr > bestCorr) {
                bestCorr = normCorr
                bestLag = lag
            }
        }
        return if (bestLag > 0 && bestCorr > 0.32) {
            SAMPLE_RATE_HZ.toFloat() / bestLag.toFloat()
        } else {
            null
        }
    }

    private fun buildMelFilterBank(): Array<FloatArray> {
        val halfN = FRAME_SIZE / 2 + 1
        val lowMel = hzToMel(80.0)
        val highMel = hzToMel(7600.0)
        val melPoints = DoubleArray(NUM_MEL_FILTERS + 2) { i ->
            lowMel + (highMel - lowMel) * i / (NUM_MEL_FILTERS + 1)
        }
        val binIndices = IntArray(melPoints.size) { i ->
            val hz = melToHz(melPoints[i])
            ((FRAME_SIZE + 1) * hz / SAMPLE_RATE_HZ).toInt().coerceIn(0, halfN - 1)
        }

        return Array(NUM_MEL_FILTERS) { m ->
            val weights = FloatArray(halfN)
            val left = binIndices[m]
            val center = binIndices[m + 1]
            val right = binIndices[m + 2]
            if (center > left) {
                for (k in left..center) {
                    weights[k] = ((k - left).toDouble() / (center - left)).toFloat()
                }
            }
            if (right > center) {
                for (k in center..right) {
                    weights[k] = ((right - k).toDouble() / (right - center)).toFloat()
                }
            }
            weights
        }
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                val half = len / 2
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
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

    private fun normalizeL2(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) sumSq += v * v
        val norm = sqrt(sumSq).toFloat()
        if (norm <= 1e-6f) return vec
        return FloatArray(vec.size) { i -> vec[i] / norm }
    }
}

/**
 * Encrypted on-device store for the owner's acoustic voiceprint embeddings (Android Keystore AES-256-GCM).
 */
class OwnerVoiceprintStore(
    context: Context,
    private val crypto: CryptoEngine,
) {
    private val prefs = context.applicationContext.getSharedPreferences("friday_owner_voiceprint_v1", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun loadSamples(): List<OwnerVoiceprintSample> {
        val encrypted = prefs.getString(KEY_SAMPLES, null) ?: return emptyList()
        return runCatching {
            val raw = crypto.decryptString(encrypted)
            json.decodeFromString<List<OwnerVoiceprintSample>>(raw)
        }.getOrDefault(emptyList())
    }

    fun addSample(sample: OwnerVoiceprintSample): List<OwnerVoiceprintSample> {
        val updated = (loadSamples() + sample).takeLast(MAX_SAMPLES)
        val encoded = crypto.encryptString(json.encodeToString(updated))
        prefs.edit().putString(KEY_SAMPLES, encoded).apply()
        return updated
    }

    fun clearAll() {
        prefs.edit().remove(KEY_SAMPLES).apply()
    }

    companion object {
        private const val KEY_SAMPLES = "encrypted_owner_samples"
        const val MAX_SAMPLES = 8
        val ENROLLMENT_PROMPTS = listOf(
            "Hey FRIDAY, this is my voice. Activate owner voice lock.",
            "FRIDAY, check my schedule, set a five minute timer, and open world monitor.",
            "Good evening FRIDAY, verify my voiceprint and keep all other voices out.",
            "Hey FRIDAY, play my favorite song on Spotify right now.",
            "Hey FRIDAY, what is the weather in Bacolod City today?",
        )
    }
}
