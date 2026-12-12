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

    @Test
    fun `extractWakeCommand detects Hey FRIDAY and extracts one-breath commands`() {
        val (m1, cmd1) = WakeWordMatcher.extractWakeCommand("Hey Friday")
        assertTrue(m1)
        assertTrue(cmd1.isEmpty())

        val (m2, cmd2) = WakeWordMatcher.extractWakeCommand("Hey Friday, play Multo on Spotify")
        assertTrue(m2)
        assertTrue("Expected extracted command, got: '$cmd2'", cmd2 == "play Multo on Spotify")

        val (m3, cmd3) = WakeWordMatcher.extractWakeCommand("Okay fry day what time is it")
        assertTrue(m3)
        assertTrue(cmd3 == "what time is it")

        val (m4, _) = WakeWordMatcher.extractWakeCommand("Let's grab coffee tomorrow afternoon")
        assertFalse(m4)

        // Repeated wake phrase ("Hey Friday hey Friday") must open active listening, NOT send "hey Friday" to LLM
        val (m5, cmd5) = WakeWordMatcher.extractWakeCommand("Hey Friday hey Friday")
        assertTrue(m5)
        assertTrue("Expected empty trailing command on repeated wake phrase, got: '$cmd5'", cmd5.isEmpty())

        val (m6, cmd6) = WakeWordMatcher.extractWakeCommand("Hey Friday, hey")
        assertTrue(m6)
        assertTrue(cmd6.isEmpty())

        // Multi-hypothesis N-best matching recovers when hypothesis #1 slightly mishears "Friday"
        val (m7, cmd7) = WakeWordMatcher.extractWakeCommandFromHypotheses(
            listOf("Hey fried play Multo", "Hey Friday, play Multo on Spotify"),
        )
        assertTrue(m7)
        assertTrue("Expected extracted N-best command, got: '$cmd7'", cmd7 == "play Multo on Spotify")

        // Real SODA en-GB phonetic slip ("Hey friendly") matches with prefix, while casual "very friendly" does NOT
        val (m8, cmd8) = WakeWordMatcher.extractWakeCommand("Hey friendly")
        assertTrue("Expected 'Hey friendly' phonetic wake match", m8)
        assertTrue(cmd8.isEmpty())
        val (m9, _) = WakeWordMatcher.extractWakeCommand("He is very friendly today")
        assertFalse("Must NOT false-trigger on standalone 'friendly'", m9)

        // Software ASR gain normalization boosts quiet speech cleanly without clipping
        val quietPcm = ShortArray(4000) { i -> (sin(2.0 * PI * 300.0 * i / 16000.0) * 1400.0).toInt().toShort() }
        val boosted = VoiceController.normalizePcmForAsr(quietPcm)
        val quietPeak = quietPcm.maxOf { kotlin.math.abs(it.toInt()) }
        val boostedPeak = boosted.maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("Expected ASR normalizer to boost quiet peak ($quietPeak -> $boostedPeak)", boostedPeak > quietPeak * 2)

        // Listening chime synthesizer produces clean non-empty bounded PCM
        val wakePcm = VoiceController.synthesizeListeningCuePcm(isWakeChime = true)
        val tapPcm = VoiceController.synthesizeListeningCuePcm(isWakeChime = false)
        assertTrue(wakePcm.size > 2000)
        assertTrue(tapPcm.size > 1000)
        assertTrue(wakePcm.any { it != 0.toShort() })

        // Narrow gaming-context ASR slip cleanup ("evaluate matches" -> "Valorant matches") preserves normal English
        assertTrue(VoiceController.normalizeDomainTranscript("Are there any evaluate matches today") == "Are there any Valorant matches today")
        assertTrue(VoiceController.normalizeDomainTranscript("Please evaluate my essay") == "Please evaluate my essay")
    }

    private fun synthesizePhraseSignal(freqHz: Double, amp: Double): ShortArray {
        val len = 12000
        return ShortArray(len) { i ->
            val env = sin(PI * i / len)
            (sin(2.0 * PI * freqHz * i / WakeWordMatcher.SAMPLE_RATE_HZ) * amp * env).toInt().toShort()
        }
    }
}
