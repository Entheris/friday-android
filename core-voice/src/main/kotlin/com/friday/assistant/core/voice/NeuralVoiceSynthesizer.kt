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

enum class SynthesizedAudioFormat {
    PCM_16BIT,
    MP3,
}

data class SynthesizedAudio(
    val pcm16Bytes: ByteArray,
    val sampleRateHz: Int,
    val engineLabel: String,
    val format: SynthesizedAudioFormat = SynthesizedAudioFormat.PCM_16BIT,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SynthesizedAudio) return false
        return sampleRateHz == other.sampleRateHz &&
            engineLabel == other.engineLabel &&
            format == other.format &&
            pcm16Bytes.contentEquals(other.pcm16Bytes)
    }

    override fun hashCode(): Int {
        var result = pcm16Bytes.contentHashCode()
        result = 31 * result + sampleRateHz
        result = 31 * result + engineLabel.hashCode()
        result = 31 * result + format.hashCode()
        return result
    }
}

/**
 * Studio-quality neural TTS synthesizer supporting:
 * 1) ElevenLabs Neural Speech (`eleven_flash_v2_5` / `eleven_multilingual_v2` / `eleven_turbo_v2_5`) returning universal `mp3_44100_128` (works on Free + Paid tiers).
 * 2) Gemini Native Speech Generation (`gemini-2.5-flash-preview-tts` / `gemini-2.5-pro-preview-tts`) using the user's existing Gemini API key.
 * 3) OpenAI Neural TTS (`gpt-4o-mini-tts`) returning raw 24 kHz 16-bit mono PCM.
 */
class NeuralVoiceSynthesizer(
    private val geminiApiKeyProvider: () -> String?,
    private val openAiApiKeyProvider: () -> String?,
    private val elevenLabsApiKeyProvider: () -> String? = { null },
    private val openAiBaseUrlProvider: () -> String = { "https://api.openai.com/v1" },
    private val geminiBaseUrl: String = "https://generativelanguage.googleapis.com",
    private val elevenLabsBaseUrl: String = "https://api.elevenlabs.io",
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

    /**
     * Synthesizes ultra-natural human speech via ElevenLabs REST v1 (`mp3_44100_128`,
     * supported on ALL ElevenLabs plans including Free Tier).
     */
    suspend fun synthesizeWithElevenLabs(
        text: String,
        voiceId: String = DEFAULT_ELEVENLABS_VOICE_ID,
        modelId: String = DEFAULT_ELEVENLABS_MODEL_ID,
        voiceLabel: String = "",
    ): Result<SynthesizedAudio> = withContext(Dispatchers.IO) {
        val apiKey = elevenLabsApiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException("ElevenLabs API key not configured yet. Add it in Settings -> Voice & AI."),
            )
        }
        val cleanText = VoiceController.sanitizeForSpeech(text).take(1100)
        if (cleanText.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Empty speech text."))
        }
        val resolvedVoiceId = voiceId.trim().ifEmpty { DEFAULT_ELEVENLABS_VOICE_ID }
        val resolvedModel = modelId.trim().ifEmpty { DEFAULT_ELEVENLABS_MODEL_ID }
        val displayVoice = voiceLabel.trim().ifEmpty {
            ELEVENLABS_VOICES.firstOrNull { it.id == resolvedVoiceId }?.label ?: resolvedVoiceId.take(10)
        }

        val payload = buildJsonObject {
            put("text", cleanText)
            put("model_id", resolvedModel)
            put(
                "voice_settings",
                buildJsonObject {
                    put("stability", 0.48)
                    put("similarity_boost", 0.78)
                    put("style", 0.18)
                    put("use_speaker_boost", true)
                },
            )
        }.toString()

        val endpoint = "${elevenLabsBaseUrl.trimEnd('/')}/v1/text-to-speech/$resolvedVoiceId?output_format=mp3_44100_128"
        val req = Request.Builder()
            .url(endpoint)
            .header("xi-api-key", apiKey)
            .header("Accept", "audio/mpeg")
            .header("Content-Type", "application/json")
            .post(payload.toRequestBody(JSON_MEDIA))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val rawErr = resp.body?.string().orEmpty()
                    val detail = extractElevenLabsError(rawErr) ?: "HTTP ${resp.code}"
                    diagnostics?.warn("NeuralVoice", "ElevenLabs TTS ($resolvedModel/$displayVoice) -> HTTP ${resp.code}: $detail")
                    val friendly = when (resp.code) {
                        401 -> "ElevenLabs API key rejected (401): $detail"
                        404 -> "ElevenLabs voice '$displayVoice' not found (404) — tap Fetch My Voices in Settings."
                        429 -> "ElevenLabs character quota/rate limit reached (429): $detail"
                        else -> "ElevenLabs TTS (${resp.code}): $detail"
                    }
                    throw IllegalStateException(friendly)
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                if (bytes.size < 128) throw IllegalStateException("ElevenLabs returned empty audio.")
                diagnostics?.info("NeuralVoice", "Synthesized ${bytes.size}B MP3 via ElevenLabs ($displayVoice / $resolvedModel)")
                SynthesizedAudio(
                    pcm16Bytes = bytes,
                    sampleRateHz = 44_100,
                    engineLabel = "ElevenLabs · $displayVoice",
                    format = SynthesizedAudioFormat.MP3,
                )
            }
        }
    }

    /**
     * Fetches the user's live ElevenLabs voice library (including cloned, saved, and Infinity voices).
     */
    suspend fun fetchElevenLabsVoices(): Result<List<NeuralVoicePreset>> = withContext(Dispatchers.IO) {
        val apiKey = elevenLabsApiKeyProvider()?.trim().orEmpty()
        if (apiKey.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Save your ElevenLabs API key first."))
        }
        val req = Request.Builder()
            .url("${elevenLabsBaseUrl.trimEnd('/')}/v1/voices")
            .header("xi-api-key", apiKey)
            .header("Accept", "application/json")
            .get()
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val detail = extractElevenLabsError(body) ?: "HTTP ${resp.code}"
                    throw IllegalStateException("ElevenLabs voices (${resp.code}): $detail")
                }
                val root = json.parseToJsonElement(body).jsonObject
                val voices = root["voices"]?.jsonArray.orEmpty().mapNotNull { el ->
                    val obj = el.jsonObject
                    val id = obj["voice_id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val rawName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    if (id.isEmpty() || rawName.isEmpty()) return@mapNotNull null
                    val shortName = rawName.substringBefore(" - ").trim().ifBlank { rawName }
                    val labels = obj["labels"]?.jsonObject
                    val accent = labels?.get("accent")?.jsonPrimitive?.contentOrNull?.trim()
                        ?.replaceFirstChar { it.uppercase() }.orEmpty()
                    val desc = labels?.get("description")?.jsonPrimitive?.contentOrNull?.trim()
                        ?.replaceFirstChar { it.uppercase() }.orEmpty()
                    val category = obj["category"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    val tone = listOf(accent, desc).filter { it.isNotBlank() }.take(2).joinToString(" · ")
                        .ifBlank { category.replaceFirstChar { it.uppercase() }.ifBlank { "Neural" } }
                    NeuralVoicePreset(id = id, label = shortName, tone = tone)
                }
                diagnostics?.info("NeuralVoice", "Fetched ${voices.size} live ElevenLabs voices")
                voices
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

    private fun extractElevenLabsError(body: String): String? = runCatching {
        val detailEl = json.parseToJsonElement(body).jsonObject["detail"] ?: return@runCatching null
        runCatching { detailEl.jsonObject["message"]?.jsonPrimitive?.contentOrNull }.getOrNull()
            ?: runCatching { detailEl.jsonPrimitive.contentOrNull }.getOrNull()
    }.getOrNull()

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
        private val RATE_REGEX = Regex("""rate=(\d+)""")
        private const val ZERO_QUOTA_COOLDOWN_MS = 6L * 60L * 60L * 1000L
        private const val DAILY_QUOTA_COOLDOWN_MS = 15L * 60L * 1000L
        const val DEFAULT_ELEVENLABS_VOICE_ID = "Xb7hH8MSUJpSbSDYk0k2"
        const val DEFAULT_ELEVENLABS_MODEL_ID = "eleven_flash_v2_5"

        val ELEVENLABS_MODELS = listOf(
            NeuralVoicePreset("eleven_flash_v2_5", "Flash v2.5", "Ultra-fast ~75ms"),
            NeuralVoicePreset("eleven_multilingual_v2", "Multilingual v2", "Studio & Taglish"),
            NeuralVoicePreset("eleven_turbo_v2_5", "Turbo v2.5", "Balanced"),
        )

        val ELEVENLABS_VOICES = listOf(
            NeuralVoicePreset("Xb7hH8MSUJpSbSDYk0k2", "Alice", "British · Crisp FRIDAY"),
            NeuralVoicePreset("XB0fDUnXU5powFXDhCwa", "Charlotte", "Smooth & Elegant"),
            NeuralVoicePreset("JBFqnCBsd6RMkjVDRZzb", "George", "British · JARVIS"),
            NeuralVoicePreset("onwK4e9ZLuTAKqWW03F9", "Daniel", "British · Composed"),
            NeuralVoicePreset("21m00Tcm4TlvDq8ikWAM", "Rachel", "Warm & Clear"),
            NeuralVoicePreset("EXAVITQu4vr4xnSDxMaL", "Sarah", "Soft & Natural"),
            NeuralVoicePreset("pFZP5JQG7iQjIQuC4Bku", "Lily", "British · Warm"),
            NeuralVoicePreset("nPczCjzI2devNBz1zQrb", "Brian", "Deep & Assured"),
        )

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
