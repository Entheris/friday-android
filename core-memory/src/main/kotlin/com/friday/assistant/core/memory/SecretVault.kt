package com.friday.assistant.core.memory

import android.content.Context
import android.content.SharedPreferences

/**
 * Encrypted local vault for user-supplied API keys and OAuth tokens.
 * Never embeds keys in APK assets and never logs plaintext values.
 */
interface SecretVault {
    fun putSecret(key: String, value: String)
    fun getSecret(key: String): String?
    fun removeSecret(key: String)
    fun hasSecret(key: String): Boolean = !getSecret(key).isNullOrBlank()
    fun clearAll()
}

object SecretKeys {
    const val GEMINI_API_KEY = "gemini_api_key"
    const val OPENAI_API_KEY = "openai_api_key"
    const val ELEVENLABS_API_KEY = "elevenlabs_api_key"
    const val TWITCH_CLIENT_ID = "twitch_client_id"
    const val TWITCH_ACCESS_TOKEN = "twitch_access_token"
    const val VALORANT_API_KEY = "valorant_api_key"
}

class EncryptedPrefsSecretVault(
    context: Context,
    private val crypto: CryptoEngine,
    prefsName: String = "friday_secret_vault_v1",
) : SecretVault {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override fun putSecret(key: String, value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            removeSecret(key)
            return
        }
        val encrypted = crypto.encryptString(trimmed)
        prefs.edit().putString(key, encrypted).apply()
    }

    override fun getSecret(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        return runCatching { crypto.decryptString(encoded) }.getOrNull()
    }

    override fun removeSecret(key: String) {
        prefs.edit().remove(key).apply()
    }

    override fun clearAll() {
        prefs.edit().clear().apply()
    }
}

class InMemorySecretVault : SecretVault {
    private val map = LinkedHashMap<String, String>()

    @Synchronized
    override fun putSecret(key: String, value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) map.remove(key) else map[key] = trimmed
    }

    @Synchronized
    override fun getSecret(key: String): String? = map[key]

    @Synchronized
    override fun removeSecret(key: String) {
        map.remove(key)
    }

    @Synchronized
    override fun clearAll() {
        map.clear()
    }
}
