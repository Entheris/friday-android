package com.friday.assistant.core.voice

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class NeuralVoiceSynthesizerTest {

    @Test
    fun `gemini neural tts sends audio modality and decodes 24khz pcm with failover`() = runTest {
        val server = MockWebServer()
        val fakePcm = ByteArray(512) { (it % 120).toByte() }
        val encodedPcm = Base64.getEncoder().encodeToString(fakePcm)

        // First TTS model returns 503 high demand, second succeeds cleanly
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Model busy"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [{
                    "content": {
                      "parts": [{
                        "inlineData": {
                          "mimeType": "audio/L16;codec=pcm;rate=24000",
                          "data": "$encodedPcm"
                        }
                      }]
                    }
                  }]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val synth = NeuralVoiceSynthesizer(
                geminiApiKeyProvider = { "gem-test-key" },
                openAiApiKeyProvider = { null },
                geminiBaseUrl = server.url("/").toString(),
            )
            val result = synth.synthesizeWithGemini("Good evening, boss. Systems are online.", voiceName = "Aoede")
            assertTrue("Expected Gemini TTS success: ${result.exceptionOrNull()}", result.isSuccess)
            val audio = result.getOrThrow()
            assertEquals(24_000, audio.sampleRateHz)
            assertEquals(512, audio.pcm16Bytes.size)
            assertTrue(audio.engineLabel.contains("Aoede"))

            val req1 = server.takeRequest()
            assertEquals("gem-test-key", req1.getHeader("x-goog-api-key"))
            val body1 = req1.body.readUtf8()
            assertTrue(body1.contains("\"responseModalities\":[\"AUDIO\"]"))
            assertTrue(body1.contains("\"voiceName\":\"Aoede\""))
            assertTrue(req1.path.orEmpty().contains(NeuralVoiceSynthesizer.GEMINI_TTS_MODELS[0]))

            val req2 = server.takeRequest()
            assertTrue(req2.path.orEmpty().contains(NeuralVoiceSynthesizer.GEMINI_TTS_MODELS[1]))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `openai neural tts streams raw pcm and reports missing key honestly`() = runTest {
        val unconfigured = NeuralVoiceSynthesizer(
            geminiApiKeyProvider = { null },
            openAiApiKeyProvider = { null },
        )
        assertTrue(unconfigured.synthesizeWithGemini("Hi").isFailure)
        assertTrue(unconfigured.synthesizeWithOpenAi("Hi").isFailure)

        val server = MockWebServer()
        val fakePcm = ByteArray(640) { (it % 99).toByte() }
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(fakePcm)))
        server.start()
        try {
            val synth = NeuralVoiceSynthesizer(
                geminiApiKeyProvider = { null },
                openAiApiKeyProvider = { "sk-test-openai" },
                openAiBaseUrlProvider = { server.url("/v1").toString() },
            )
            val res = synth.synthesizeWithOpenAi("Bacolod weather is clear today.", voiceName = "nova")
            assertTrue(res.isSuccess)
            val audio = res.getOrThrow()
            assertEquals(24_000, audio.sampleRateHz)
            assertEquals(640, audio.pcm16Bytes.size)
            assertEquals("openai/nova", audio.engineLabel)

            val req = server.takeRequest()
            assertEquals("Bearer sk-test-openai", req.getHeader("Authorization"))
            assertEquals("/v1/audio/speech", req.path)
            val body = req.body.readUtf8()
            assertTrue(body.contains("\"model\":\"gpt-4o-mini-tts\""))
            assertTrue(body.contains("\"response_format\":\"pcm\""))
            assertTrue(body.contains("\"voice\":\"nova\""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `voice controller splits long replies cleanly at sentence boundaries for fast first audio`() {
        val short = "Online and ready, boss."
        val (s1, s2) = VoiceController.splitForFastStart(short)
        assertEquals(short, s1)
        assertEquals("", s2)

        val long = "Boss, Bacolod is quite eventful right now. Today marks a major milestone as Bacolod hosts the first MMFF Grand Float Parade outside Metro Manila. On the sports front, the city is preparing for Batang Pinoy this Saturday, and local hospitals are on Code White for incoming athletes and holiday visitors."
        val (lead, rest) = VoiceController.splitForFastStart(long)
        assertTrue("Lead should end cleanly at sentence boundary: $lead", lead.endsWith("."))
        assertTrue(lead.length in 75..250)
        assertTrue(rest.startsWith("On the sports front"))
    }

    @Test
    fun `gemini tts caches limit-zero 429 models so subsequent calls skip wasted retries`() = runTest {
        val server = MockWebServer()
        // Call 1: flash returns transient 503, pro returns 429 limit: 0 -> pro gets cached on cooldown
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Temporary load"}}"""))
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"Quota exceeded, limit: 0, model: gemini-2.5-pro-tts"}}"""))
        // Call 2: flash returns 503 again -> pro MUST be skipped (total server requests stays 3, not 4!)
        server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"message":"Temporary load"}}"""))
        server.start()
        try {
            val synth = NeuralVoiceSynthesizer(
                geminiApiKeyProvider = { "gem-free-tier-key" },
                openAiApiKeyProvider = { null },
                geminiBaseUrl = server.url("/").toString(),
            )
            assertTrue(synth.synthesizeWithGemini("First line").isFailure)
            assertTrue(synth.synthesizeWithGemini("Second line").isFailure)
            assertEquals("Expected pro limit:0 model to be skipped on 2nd attempt", 3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
