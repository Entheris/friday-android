package com.friday.assistant.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class SpeakerVoiceprintTest {

    @Test
    fun `speaker verifier accepts enrolled owner voice and rejects different speaker`() {
        // Enroll Speaker A (lower pitch ~125 Hz, darker vocal-tract formants)
        val enroll1 = synthesizeVoice(f0Hz = 122.0, formants = doubleArrayOf(500.0, 1450.0, 2450.0), durationSec = 1.6)
        val enroll2 = synthesizeVoice(f0Hz = 127.0, formants = doubleArrayOf(520.0, 1500.0, 2500.0), durationSec = 1.6)
        val enroll3 = synthesizeVoice(f0Hz = 131.0, formants = doubleArrayOf(490.0, 1480.0, 2420.0), durationSec = 1.6)

        val templates = listOf(enroll1, enroll2, enroll3).mapIndexed { idx, pcm ->
            val ext = SpeakerVoiceprintExtractor.extract(pcm)
            assertNotNull("Enrollment sample $idx must extract voiceprint", ext)
            OwnerVoiceprintSample(
                id = "s-$idx",
                promptLabel = "prompt-$idx",
                embedding = ext!!.embedding,
                meanPitchHz = ext.meanPitchHz,
                voicedFrameCount = ext.voicedFrames,
            )
        }

        // New utterance from same Speaker A (slightly varied cadence/pitch)
        val ownerTestPcm = synthesizeVoice(f0Hz = 125.0, formants = doubleArrayOf(510.0, 1490.0, 2480.0), durationSec = 1.5)
        val ownerResult = SpeakerVoiceprintExtractor.verify(ownerTestPcm, templates, threshold = 0.80f)
        assertTrue("Owner voice should be verified (got ${ownerResult.similarityScore}): ${ownerResult.reason}", ownerResult.isOwner)
        assertTrue(ownerResult.similarityScore >= 0.80f)

        // Different Speaker B (higher pitch ~235 Hz, brighter vocal-tract formants)
        val intruderPcm = synthesizeVoice(f0Hz = 235.0, formants = doubleArrayOf(820.0, 2350.0, 3550.0), durationSec = 1.5)
        val intruderResult = SpeakerVoiceprintExtractor.verify(intruderPcm, templates, threshold = 0.80f)
        assertFalse("Different speaker must be rejected (got ${intruderResult.similarityScore})", intruderResult.isOwner)
        assertTrue(
            "Owner score (${ownerResult.similarityScore}) should substantially exceed intruder score (${intruderResult.similarityScore})",
            ownerResult.similarityScore - intruderResult.similarityScore > 0.20f,
        )
    }

    @Test
    fun `speaker extractor rejects silence and wav encoder writes valid header`() {
        val silence = ShortArray(16_000) { 0 }
        assertNull(SpeakerVoiceprintExtractor.extract(silence))

        val pcm = ShortArray(800) { i -> (sin(2.0 * PI * 440.0 * i / 16000.0) * 10000).toInt().toShort() }
        val wav = SpeakerVoiceprintExtractor.encodePcmToWav(pcm, 16_000)
        assertEquals(44 + pcm.size * 2, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4), Charsets.US_ASCII))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12), Charsets.US_ASCII))
        assertEquals("data", String(wav.copyOfRange(36, 40), Charsets.US_ASCII))
    }

    @Test
    fun `speaker verifier stays accurate despite brief tap spike and asr trim shrinks wav cleanly`() {
        val enroll1 = synthesizeVoice(f0Hz = 130.0, formants = doubleArrayOf(500.0, 1480.0, 2450.0), durationSec = 1.6)
        val enroll2 = synthesizeVoice(f0Hz = 133.0, formants = doubleArrayOf(515.0, 1500.0, 2480.0), durationSec = 1.6)
        val templates = listOf(enroll1, enroll2).mapIndexed { idx, pcm ->
            val ext = SpeakerVoiceprintExtractor.extract(pcm)!!
            OwnerVoiceprintSample("t-$idx", "p-$idx", ext.embedding, ext.meanPitchHz, ext.voicedFrames)
        }

        // Inject a loud finger-tap transient spike + 1.5s leading/trailing silence around a short 1.0s command
        val speech = synthesizeVoice(f0Hz = 131.0, formants = doubleArrayOf(510.0, 1490.0, 2470.0), durationSec = 1.0)
        val padded = ShortArray(16_000 * 4) // 4 seconds total
        for (i in 0 until 200) padded[i] = 30_000 // loud tap thud at beginning
        System.arraycopy(speech, 0, padded, 24_000, speech.size) // speech at 1.5s..2.5s

        val verifyRes = SpeakerVoiceprintExtractor.verify(padded, templates, threshold = 0.76f)
        assertTrue("Tap spike must not cause false rejection (score=${verifyRes.similarityScore})", verifyRes.isOwner)

        val (compactPcm, sr) = SpeakerVoiceprintExtractor.trimAndDownsampleForAsr(padded)
        assertEquals(8_000, sr)
        val rawWav = SpeakerVoiceprintExtractor.encodePcmToWav(padded, 16_000)
        val compactWav = SpeakerVoiceprintExtractor.encodePcmToWav(compactPcm, sr)
        assertTrue(
            "Compact 8kHz trimmed WAV (${compactWav.size}B) must be <40% of raw 16kHz WAV (${rawWav.size}B)",
            compactWav.size < rawWav.size * 0.40,
        )

        val trimmed16k = SpeakerVoiceprintExtractor.trimSilence16k(padded, maxSeconds = 6)
        assertTrue(
            "Trimmed 16kHz PCM (${trimmed16k.size}) must strip long leading/trailing silence from ${padded.size}",
            trimmed16k.size < padded.size / 2,
        )
    }

    @Test
    fun `content-invariant core timbre verifier accepts softer owner voice while blocking different speaker`() {
        val enroll1 = synthesizeVoice(f0Hz = 128.0, formants = doubleArrayOf(500.0, 1480.0, 2450.0), durationSec = 1.6)
        val enroll2 = synthesizeVoice(f0Hz = 132.0, formants = doubleArrayOf(515.0, 1510.0, 2490.0), durationSec = 1.6)
        val templates = listOf(enroll1, enroll2).mapIndexed { idx, pcm ->
            val ext = SpeakerVoiceprintExtractor.extract(pcm)!!
            OwnerVoiceprintSample("c-$idx", "p-$idx", ext.embedding, ext.meanPitchHz, ext.voicedFrames)
        }

        // Softer desk-distance owner voice (scaled to 22% amplitude) with slight natural cadence shift
        val softOwner = synthesizeVoice(f0Hz = 126.0, formants = doubleArrayOf(505.0, 1495.0, 2460.0), durationSec = 1.3)
        val quietOwner = ShortArray(softOwner.size) { i -> (softOwner[i] * 0.22).toInt().toShort() }
        val ownerCheck = SpeakerVoiceprintExtractor.verify(quietOwner, templates, threshold = 0.74f)
        assertTrue("Softer desk-distance owner voice must verify cleanly (got ${ownerCheck.similarityScore}): ${ownerCheck.reason}", ownerCheck.isOwner)
        assertTrue("Reason should report crisp percentage match: ${ownerCheck.reason}", ownerCheck.reason.contains("% match"))

        // Different speaker at similar volume must still be rejected
        val otherSpeaker = synthesizeVoice(f0Hz = 225.0, formants = doubleArrayOf(790.0, 2280.0, 3420.0), durationSec = 1.3)
        val otherCheck = SpeakerVoiceprintExtractor.verify(otherSpeaker, templates, threshold = 0.74f)
        assertFalse("Different speaker must remain rejected (got ${otherCheck.similarityScore})", otherCheck.isOwner)
    }

    /**
     * Synthesizes a harmonic pulse train shaped by Gaussian vocal-tract formant resonances.
     */
    private fun synthesizeVoice(f0Hz: Double, formants: DoubleArray, durationSec: Double): ShortArray {
        val sr = SpeakerVoiceprintExtractor.SAMPLE_RATE_HZ
        val len = (sr * durationSec).toInt()
        val out = ShortArray(len)
        val maxHarmonic = (3800.0 / f0Hz).toInt().coerceAtLeast(5)
        val harmonicWeights = DoubleArray(maxHarmonic + 1) { h ->
            if (h == 0) 0.0 else {
                val freq = h * f0Hz
                var gain = 0.08 / h
                for (f in formants) {
                    val bw = 180.0
                    gain += exp(-0.5 * ((freq - f) / bw) * ((freq - f) / bw))
                }
                gain
            }
        }

        for (i in 0 until len) {
            val t = i.toDouble() / sr
            val env = sin(PI * i / len).coerceAtLeast(0.0)
            var sample = 0.0
            for (h in 1..maxHarmonic) {
                sample += harmonicWeights[h] * sin(2.0 * PI * (h * f0Hz) * t)
            }
            val scaled = (sample * env * 4200.0).coerceIn(-30000.0, 30000.0)
            out[i] = scaled.toInt().toShort()
        }
        return out
    }
}
