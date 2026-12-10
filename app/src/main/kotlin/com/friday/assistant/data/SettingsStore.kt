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
        return runCatching { json.decodeFromString<AssistantSettings>(raw) }.getOrDefault(AssistantSettings())
    }

    fun save(settings: AssistantSettings) {
        prefs.edit().putString(KEY_SETTINGS, json.encodeToString(settings)).apply()
    }

    companion object {
        private const val KEY_SETTINGS = "assistant_settings_json"
    }
}
