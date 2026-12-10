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
        val migratedFeeds = if (decoded.customRssFeeds == AssistantSettings.LEGACY_V1_GLOBAL_FEEDS && !prefs.getBoolean(KEY_PH_DEFAULTS_APPLIED, false)) {
            AssistantSettings.DEFAULT_PH_FOCUSED_FEEDS
        } else {
            decoded.customRssFeeds
        }
        val result = decoded.copy(defaultCity = migratedCity, customRssFeeds = migratedFeeds)
        if (!prefs.getBoolean(KEY_PH_DEFAULTS_APPLIED, false)) {
            prefs.edit().putBoolean(KEY_PH_DEFAULTS_APPLIED, true).apply()
            save(result)
        }
        return result
    }

    fun save(settings: AssistantSettings) {
        prefs.edit()
            .putString(KEY_SETTINGS, json.encodeToString(settings))
            .putBoolean(KEY_PH_DEFAULTS_APPLIED, true)
            .apply()
    }

    companion object {
        private const val KEY_SETTINGS = "assistant_settings_json"
        private const val KEY_PH_DEFAULTS_APPLIED = "ph_defaults_migrated_v1"
    }
}
