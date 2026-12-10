package com.friday.assistant.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WakeWordMatcherTest {

    @Test
    fun `wake word matcher matches similar acoustic contour and rejects silence`() {
        val sampleA = synthesizePhraseSignal(freqHz = 440.0, amp = 12000.0)
        val sampleB = synthesizePhraseSignal(freqHz = 455.0, amp = 9500.0)
        val silence = ShortArray(8000) { 0 }

        val sigA = WakeWordMatcher.extractSignature(sampleA)
        val sigB = WakeWordMatcher.extractSignature(sampleB)
        val sigSilence = WakeWordMatcher.extractSignature(silence)

        assertTrue(sigA.isNotEmpty())
        assertTrue(sigSilence.isEmpty())

        val template = WakeWordTemplate(id = "t1", phrase = "hey friday", envelopeVector = sigA)
        val score = WakeWordMatcher.bestMatchScore(sigB, listOf(template))
        assertTrue("Similar enrolled pattern should score high (was $score)", score > 0.90f)
        assertTrue(WakeWordMatcher.isMatch(sigB, listOf(template)))
        assertFalse(WakeWordMatcher.isMatch(sigSilence, listOf(template)))
    }

    private fun synthesizePhraseSignal(freqHz: Double, amp: Double): ShortArray {
        val len = 12000
        return ShortArray(len) { i ->
            val env = sin(PI * i / len)
            (sin(2.0 * PI * freqHz * i / WakeWordMatcher.SAMPLE_RATE_HZ) * amp * env).toInt().toShort()
        }
    }
}
