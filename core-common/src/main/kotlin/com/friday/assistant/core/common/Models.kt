package com.friday.assistant.core.common

import kotlinx.serialization.Serializable
import java.util.UUID

enum class AssistantState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    AWAITING_CONFIRMATION,
    ERROR,
}

@Serializable
enum class MessageRole {
    USER,
    ASSISTANT,
    TOOL,
    SYSTEM,
}

@Serializable
enum class AiProviderType {
    GEMINI,
    OPENAI_COMPATIBLE,
    OFFLINE_ONLY,
}

@Serializable
enum class VisualSource {
    SCREEN_SHARE,
    CAMERA,
    GALLERY,
}

@Serializable
data class ToolTraceEntry(
    val toolName: String,
    val argumentsSummary: String,
    val status: String,
    val durationMs: Long = 0L,
    val outputPreview: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

@Serializable
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: MessageRole,
    val content: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val toolTrace: List<ToolTraceEntry> = emptyList(),
    val attachmentSummary: String? = null,
    val modelUsed: String? = null,
    val isError: Boolean = false,
    val sessionId: String = DEFAULT_SESSION_ID,
) {
    companion object {
        const val DEFAULT_SESSION_ID = "default"
    }
}

@Serializable
data class ChatSessionSummary(
    val id: String,
    val title: String,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messageCount: Int = 0,
)

@Serializable
data class MemoryFact(
    val id: String = UUID.randomUUID().toString(),
    val key: String,
    val value: String,
    val category: String = "general",
    val source: String = "user",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class NoteItem(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val body: String = "",
    val reminderTimeMs: Long? = null,
    val dueDateIso: String = "",
    val dueDateLabel: String = "",
    val isDone: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis(),
)

data class LiveTelemetrySnapshot(
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val batteryTempC: Float = 0f,
    val networkLabel: String = "Offline",
    val isNetworkOnline: Boolean = false,
    val availableRamGb: Float = 0f,
    val totalRamGb: Float = 0f,
    val freeStorageGb: Float = 0f,
    val totalStorageGb: Float = 0f,
    val lastResponseLatencyMs: Long = 0L,
    val verifiedChecksSessionCount: Int = 0,
    val capturedAtMs: Long = System.currentTimeMillis(),
)

@Serializable
data class CustomWebhookTool(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String,
    val url: String,
    val method: String = "POST",
    val headersJson: String = "{}",
    val bodyTemplate: String = """{"input":"{{input}}"}""",
    val requiresConfirmation: Boolean = true,
    val enabled: Boolean = true,
)

data class VisualFrame(
    val jpegBytes: ByteArray,
    val width: Int,
    val height: Int,
    val source: VisualSource,
    val capturedAtMs: Long = System.currentTimeMillis(),
    val label: String = source.name,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VisualFrame) return false
        return width == other.width &&
            height == other.height &&
            source == other.source &&
            capturedAtMs == other.capturedAtMs &&
            label == other.label &&
            jpegBytes.contentEquals(other.jpegBytes)
    }

    override fun hashCode(): Int {
        var result = jpegBytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + source.hashCode()
        result = 31 * result + capturedAtMs.hashCode()
        return result
    }
}

@Serializable
enum class ThemePreset(val label: String, val subtitle: String) {
    CYBER_VIOLET("Cyber Violet", "Deep Space & Ice Indigo"),
    ARC_CYAN("Arc Cyan", "Obsidian & Hologram Blue"),
    LIQUID_TITANIUM("Liquid Titanium", "Stealth Monochrome Glass"),
    CRIMSON_TECH("Crimson Tech", "Onyx & Scarlet HUD"),
    EMERALD_MATRIX("Emerald Matrix", "Deep Black & Neon Teal"),
    CYBER_PINK("Cyber Pink", "Velvet Plum & Neon Rose"),
}

@Serializable
enum class VoiceEngineMode(val label: String) {
    ELEVENLABS_NEURAL("ElevenLabs"),
    GEMINI_NEURAL("Neural (Gemini)"),
    OPENAI_NEURAL("Neural (OpenAI)"),
    SYSTEM_OFFLINE("Device TTS"),
}

@Serializable
enum class VoiceLockStrictness(val threshold: Float, val label: String) {
    RELAXED(0.68f, "Relaxed (68%)"),
    BALANCED(0.74f, "Balanced (74%)"),
    STRICT(0.82f, "Strict (82%)"),
}

data class AudioClip(
    val wavBytes: ByteArray,
    val mimeType: String = "audio/wav",
    val durationMs: Long = 0L,
    val ownerScore: Float? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioClip) return false
        return mimeType == other.mimeType &&
            durationMs == other.durationMs &&
            ownerScore == other.ownerScore &&
            wavBytes.contentEquals(other.wavBytes)
    }

    override fun hashCode(): Int {
        var result = wavBytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + durationMs.hashCode()
        return result
    }
}

@Serializable
data class AssistantSettings(
    val userNickname: String = "boss",
    val providerType: AiProviderType = AiProviderType.GEMINI,
    val geminiModel: String = "gemini-2.5-flash",
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiModel: String = "gpt-4o-mini",
    val voiceEnabled: Boolean = true,
    val autoSpeakReplies: Boolean = true,
    val voiceEngineMode: VoiceEngineMode = VoiceEngineMode.GEMINI_NEURAL,
    val neuralVoiceName: String = "Aoede",
    val openAiVoiceName: String = "nova",
    val elevenLabsVoiceId: String = "Xb7hH8MSUJpSbSDYk0k2",
    val elevenLabsVoiceName: String = "Alice",
    val elevenLabsModelId: String = "eleven_flash_v2_5",
    val ttsSpeechRate: Float = 1.02f,
    val ttsPitch: Float = 1.0f,
    val ttsVoiceName: String = "",
    val themePreset: ThemePreset = ThemePreset.CYBER_VIOLET,
    val wakeWordEnabled: Boolean = false,
    val wakeWordPhrase: String = "hey friday",
    val ownerVoiceLockEnabled: Boolean = false,
    val voiceLockStrictness: VoiceLockStrictness = VoiceLockStrictness.BALANCED,
    val optInWeather: Boolean = true,
    val optInWorldMonitor: Boolean = true,
    val optInWebSearch: Boolean = true,
    val optInTwitch: Boolean = false,
    val optInValorant: Boolean = true,
    val optInGamingCommunity: Boolean = true,
    val optInNotifications: Boolean = false,
    val optInWebhooks: Boolean = false,
    val optInLocationForWeather: Boolean = true,
    val hasPromptedLocationPermission: Boolean = false,
    val defaultCity: String = "Bacolod City",
    val customRssFeeds: List<String> = DEFAULT_PH_FOCUSED_FEEDS,
    val valorantEndpointUrl: String = "",
) {
    fun optInMap(): Map<String, Boolean> = mapOf(
        OptInKeys.WEATHER to optInWeather,
        OptInKeys.WORLD_MONITOR to optInWorldMonitor,
        OptInKeys.WEB_SEARCH to optInWebSearch,
        OptInKeys.TWITCH to optInTwitch,
        OptInKeys.VALORANT to optInValorant,
        OptInKeys.GAMING_COMMUNITY to optInGamingCommunity,
        OptInKeys.NOTIFICATIONS to optInNotifications,
        OptInKeys.WEBHOOKS to optInWebhooks,
    )

    companion object {
        val DEFAULT_PH_FOCUSED_FEEDS = listOf(
            "https://visayandailystar.com/feed/",
            "https://digicastnegros.com/feed/",
            "https://data.gmanetwork.com/gno/rss/news/feed.xml",
            "https://newsinfo.inquirer.net/feed",
            "https://www.rappler.com/feed/",
            "https://www.philstar.com/rss/headlines",
            "https://feeds.bbci.co.uk/news/world/asia/rss.xml",
        )

        val PREVIOUS_PH_FEEDS_V1 = listOf(
            "https://data.gmanetwork.com/gno/rss/news/feed.xml",
            "https://newsinfo.inquirer.net/feed",
            "https://www.rappler.com/feed/",
            "https://www.philstar.com/rss/headlines",
            "https://feeds.bbci.co.uk/news/world/asia/rss.xml",
        )

        val LEGACY_V1_GLOBAL_FEEDS = listOf(
            "https://feeds.bbci.co.uk/news/world/rss.xml",
            "https://www.nasa.gov/rss/dyn/breaking_news.rss",
            "https://feeds.arstechnica.com/arstechnica/technology-lab",
        )
    }
}

object OptInKeys {
    const val WEATHER = "weather"
    const val WORLD_MONITOR = "world_monitor"
    const val WEB_SEARCH = "web_search"
    const val TWITCH = "twitch"
    const val VALORANT = "valorant"
    const val GAMING_COMMUNITY = "gaming_community"
    const val NOTIFICATIONS = "notifications"
    const val WEBHOOKS = "webhooks"
}
