package com.friday.assistant.data

import android.content.Context
import com.friday.assistant.core.common.AssistantSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("friday_settings_v1", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): AssistantSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AssistantSettings()
        val decoded = runCatching { json.decodeFromString<AssistantSettings>(raw) }.getOrDefault(AssistantSettings())
        // Clean one-time migration from untouched v1 global defaults to Bacolod City + Philippines-focused feeds
        val migratedCity = if (decoded.defaultCity == "Manila" && !prefs.getBoolean(KEY_PH_DEFAULTS_APPLIED, false)) {
            "Bacolod City"
        } else {
            decoded.defaultCity
        }
        val migratedFeeds = when {
            !prefs.getBoolean(KEY_BACOLOD_FEEDS_APPLIED, false) &&
                (decoded.customRssFeeds == AssistantSettings.LEGACY_V1_GLOBAL_FEEDS ||
                    decoded.customRssFeeds == AssistantSettings.PREVIOUS_PH_FEEDS_V1) -> AssistantSettings.DEFAULT_PH_FOCUSED_FEEDS
            else -> decoded.customRssFeeds
        }
        // Repair legacy overloaded default model or partial URL values once without losing user keys/preferences
        val repairedModel = if (decoded.geminiModel == "gemini-4-hydrogen" && !prefs.getBoolean(KEY_FLASH_DEFAULT_APPLIED, false)) {
            "gemini-2.5-flash"
        } else {
            decoded.geminiModel
        }
        val repairedOpenAiUrl = if (!decoded.openAiBaseUrl.startsWith("http://") && !decoded.openAiBaseUrl.startsWith("https://")) {
            "https://api.openai.com/v1"
        } else {
            decoded.openAiBaseUrl
        }
        val v140Applied = prefs.getBoolean(KEY_V140_GAMING_THEME_APPLIED, false)
        val v190LocationApplied = prefs.getBoolean(KEY_V190_LOCATION_WEATHER_APPLIED, false)
        val result = decoded.copy(
            defaultCity = migratedCity,
            customRssFeeds = migratedFeeds,
            geminiModel = repairedModel,
            openAiBaseUrl = repairedOpenAiUrl,
            optInValorant = if (!v140Applied) true else decoded.optInValorant,
            optInGamingCommunity = if (!v140Applied) true else decoded.optInGamingCommunity,
            optInWeather = if (!v140Applied) true else decoded.optInWeather,
            optInWorldMonitor = if (!v140Applied) true else decoded.optInWorldMonitor,
            optInWebSearch = if (!v140Applied) true else decoded.optInWebSearch,
            optInLocationForWeather = if (!v190LocationApplied) true else decoded.optInLocationForWeather,
        )
        if (!prefs.getBoolean(KEY_PH_DEFAULTS_APPLIED, false) ||
            !prefs.getBoolean(KEY_FLASH_DEFAULT_APPLIED, false) ||
            !prefs.getBoolean(KEY_BACOLOD_FEEDS_APPLIED, false) ||
            !v140Applied ||
            !v190LocationApplied
        ) {
            prefs.edit()
                .putBoolean(KEY_PH_DEFAULTS_APPLIED, true)
                .putBoolean(KEY_FLASH_DEFAULT_APPLIED, true)
                .putBoolean(KEY_BACOLOD_FEEDS_APPLIED, true)
                .putBoolean(KEY_V140_GAMING_THEME_APPLIED, true)
                .putBoolean(KEY_V190_LOCATION_WEATHER_APPLIED, true)
                .apply()
            save(result)
        }
        return result
    }

    fun save(settings: AssistantSettings) {
        prefs.edit()
            .putString(KEY_SETTINGS, json.encodeToString(settings))
            .putBoolean(KEY_PH_DEFAULTS_APPLIED, true)
            .putBoolean(KEY_FLASH_DEFAULT_APPLIED, true)
            .putBoolean(KEY_BACOLOD_FEEDS_APPLIED, true)
            .putBoolean(KEY_V140_GAMING_THEME_APPLIED, true)
            .putBoolean(KEY_V190_LOCATION_WEATHER_APPLIED, true)
            .apply()
    }

    companion object {
        private const val KEY_SETTINGS = "assistant_settings_json"
        private const val KEY_PH_DEFAULTS_APPLIED = "ph_defaults_migrated_v1"
        private const val KEY_FLASH_DEFAULT_APPLIED = "flash_default_migrated_v1"
        private const val KEY_BACOLOD_FEEDS_APPLIED = "bacolod_local_feeds_migrated_v1"
        private const val KEY_V140_GAMING_THEME_APPLIED = "v140_gaming_valorant_theme_v1"
        private const val KEY_V190_LOCATION_WEATHER_APPLIED = "v190_location_weather_v1"
    }
}
