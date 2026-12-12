package com.friday.assistant.core.voice

import com.friday.assistant.core.common.DiagnosticStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class NeuralVoicePreset(
    val id: String,
    val label: String,
    val tone: String,
)

data class SynthesizedAudio(
    val pcm16Bytes: ByteArray,
    val sampleRateHz: Int,
    val engineLabel: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SynthesizedAudio) return false
        return sampleRateHz == other.sampleRateHz &&
            engineLabel == other.engineLabel &&
            pcm16Bytes.contentEquals(other.pcm16Bytes)
    }

    override fun hashCode(): Int {
        var result = pcm16Bytes.contentHashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + engineLabel.hashCode()
        return result
    }
}

/**
 * Studio-quality neural TTS synthesizer supporting:
 * 1) Gemini Native Speech Generation (`gemini-2.5-flash-preview-tts` / `gemini-3.1-flash-tts`) using the user's existing Gemini API key.
 * 2) OpenAI Neural TTS (`gpt-4o-mini-tts` / `tts-1`) returning raw 24 kHz 16-bit mono PCM.
 *
 * Returns raw 16-bit little-endian mono PCM bytes ready for low-latency Android AudioTrack playback
 * with real-time RMS amplitude extraction for FRIDAY's orbital visualizer.
 */
class NeuralVoiceSynthesizer(
    private val geminiApiKeyProvider: () -> String?,
    private val openAiApiKeyProvider: () -> String?,
    private val openAiBaseUrlProvider: () -> String = { "https://api.openai.com/v1" },
    private val geminiBaseUrl: String = "https://generativelanguage.googleapis.com",
    private val httpClient: OkHttpClient = defaultTtsHttpClient(),
    private val diagnostics: DiagnosticStore? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    // Session cooldown for models that returned HTTP 429 limit:0 or daily quota exhausted
    private val modelCooldownUntilMs = ConcurrentHashMap<String, Long>()

    suspend fun synthesizeWithGemini(
        text: String,
        voiceName: String = "Aoede",
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val apiKey = geminiApiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Gemini API key not configured for neural voice."))
        }
        val cleanText = VoiceController.sanitizeForSpeech(text).take(900)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty speech text."))
        }

        val styledPrompt =
            "Say warmly, naturally, and conversationally with composed confidence: $cleanText"

        val payload = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", styledPrompt) })
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put(
                        "responseModalities",
                        buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) },
                    )
                    put(
                        "speechConfig",
                        buildJsonObject {
                            put(
                                "voiceConfig",
                                buildJsonObject {
                                    put(
                                        "prebuiltVoiceConfig",
                                        buildJsonObject {
                                            put("voiceName", voiceName.ifBlank { "Aoede" })
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }.toString()

        var lastError = "Gemini neural voice unavailable."
        val nowMs = System.currentTimeMillis()
        for (ttsModel in GEMINI_TTS_MODELS) {
            val cooldownKey = "${apiKey.hashCode()}:$ttsModel"
            val blockedUntil = modelCooldownUntilMs[cooldownKey] ?: 0L
            if (blockedUntil > nowMs) {
                lastError = "Gemini TTS ($ttsModel) quota cooldown active — using instant HD fallback."
                continue
            }

            val endpoint = "${geminiBaseUrl.trimEnd('/')}/v1beta/models/$ttsModel:generateContent"
            val req = Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", apiKey)
                .header("Content-Type", "application/json")
                .post(payload.toRequestBody(JSON_MEDIA))
                .build()

            val attempt = runCatching {
                httpClient.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val err = extractError(body) ?: "HTTP ${resp.code}"
                        diagnostics?.warn("NeuralVoice", "Gemini TTS ($ttsModel) -> HTTP ${resp.code}: $err")
                        if (resp.code == 429) {
                            val lowerErr = err.lowercase()
                            when {
                                lowerErr.contains("limit: 0") -> {
                                    modelCooldownUntilMs[cooldownKey] = nowMs + ZERO_QUOTA_COOLDOWN_MS
                                }
                                lowerErr.contains("per day") -> {
                                    modelCooldownUntilMs[cooldownKey] = nowMs + DAILY_QUOTA_COOLDOWN_MS
                                }
                            }
                        }
                        throw IllegalStateException("HTTP ${resp.code}: $err")
                    }
                    parseGeminiAudioResponse(body, ttsModel, voiceName)
                }
            }
            if (attempt.isSuccess) {
                val audio = attempt.getOrThrow()
                diagnostics?.info("NeuralVoice", "Synthesized ${audio.pcm16Bytes.size}B PCM via ${audio.engineLabel} @ ${audio.sampleRateHz}Hz")
                return@withContext Result.success(audio)
            } else {
                lastError = attempt.exceptionOrNull()?.message ?: lastError
            }
        }
        Result.failure(IllegalStateException(lastError))
    }

    suspend fun synthesizeWithOpenAi(
        text: String,
        voiceName: String = "nova",
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val apiKey = openAiApiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("OpenAI API key not configured for neural voice."))
        }
        val cleanText = VoiceController.sanitizeForSpeech(text).take(900)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty speech text."))
        }
        val baseUrl = openAiBaseUrlProvider().trim().trimEnd('/').ifEmpty { "https://api.openai.com/v1" }
        val payload = buildJsonObject {
            put("model", "gpt-4o-mini-tts")
            put("input", cleanText)
            put("voice", voiceName.ifBlank { "nova" })
            put("response_format", "pcm")
            put("instructions", "Speak warmly, naturally, and crisply like a composed, intelligent personal AI assistant with fluid human pacing.")
        }.toString()

        val req = Request.Builder()
            .url("$baseUrl/audio/speech")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val err = extractError(resp.body?.string().orEmpty()) ?: "HTTP ${resp.code}"
                    diagnostics?.warn("NeuralVoice", "OpenAI TTS -> HTTP ${resp.code}: $err")
                    throw IllegalStateException("OpenAI TTS (${resp.code}): $err")
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.size < 100) throw IllegalStateException("OpenAI TTS returned empty audio.")
                SynthesizedAudio(
                    pcm16Bytes = bytes,
                    sampleRateHz = 24_000,
                    engineLabel = "openai/$voiceName",
                )
            }
        }
    }

    private fun parseGeminiAudioResponse(rawBody: String, model: String, voiceName: String): SynthesizedAudio {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject
            ?.get("parts")?.jsonArray.orEmpty()

        for (p in parts) {
            val obj = p.jsonObject
            val inline = obj["inlineData"]?.jsonObject ?: obj["inline_data"]?.jsonObject ?: continue
            val b64 = inline["data"]?.jsonPrimitive?.contentOrNull ?: continue
            val mime = inline["mimeType"]?.jsonPrimitive?.contentOrNull
                ?: inline["mime_type"]?.jsonPrimitive?.contentOrNull
                ?: "audio/L16;codec=pcm;rate=24000"
            val rate = RATE_REGEX.find(mime)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 24_000
            val decoded = Base64.getDecoder().decode(b64)
            if (decoded.size > 64) {
                return SynthesizedAudio(
                    pcm16Bytes = decoded,
                    sampleRateHz = rate,
                    engineLabel = "$model/$voiceName",
                )
            }
        }
        throw IllegalStateException("Gemini TTS response contained no audio inlineData.")
    }

    private fun extractError(body: String): String? = runCatching {
        json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
    }.getOrNull()

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val RATE_REGEX = Regex("""rate=(\d+)""")
        private const val ZERO_QUOTA_COOLDOWN_MS = 6L * 60L * 60L * 1000L
        private const val DAILY_QUOTA_COOLDOWN_MS = 15L * 60L * 1000L

        val GEMINI_TTS_MODELS = listOf(
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts",
        )

        val GEMINI_VOICES = listOf(
            NeuralVoicePreset("Aoede", "Aoede", "Warm & Expressive"),
            NeuralVoicePreset("Kore", "Kore", "Crisp & Confident"),
            NeuralVoicePreset("Leda", "Leda", "Smooth & Composed"),
            NeuralVoicePreset("Zephyr", "Zephyr", "Bright & Natural"),
            NeuralVoicePreset("Callirrhoe", "Callirrhoe", "Calm & Refined"),
            NeuralVoicePreset("Autonoe", "Autonoe", "Warm & Grounded"),
            NeuralVoicePreset("Charon", "Charon", "Deep & Composed"),
            NeuralVoicePreset("Fenrir", "Fenrir", "Assured & Crisp"),
        )

        val OPENAI_VOICES = listOf(
            NeuralVoicePreset("nova", "Nova", "Warm & Natural"),
            NeuralVoicePreset("sage", "Sage", "Calm & Composed"),
            NeuralVoicePreset("shimmer", "Shimmer", "Clear & Expressive"),
            NeuralVoicePreset("coral", "Coral", "Friendly & Crisp"),
            NeuralVoicePreset("onyx", "Onyx", "Deep & Refined"),
        )

        fun defaultTtsHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }
}
