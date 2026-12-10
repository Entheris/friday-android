package com.friday.assistant.feature.notifications

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CapturedNotification(
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    val postedAtMs: Long,
    val wasRedacted: Boolean = false,
)

/**
 * Redacts one-time verification codes, PINs, and password-like snippets before notifications enter FRIDAY's context.
 */
object NotificationRedactor {
    private val sensitiveKeywords = listOf(
        "otp", "one-time", "one time", "verification code", "security code", "passcode", "2fa", "login code", "pin is",
    )
    private val codeDigitsRegex = Regex("""\b\d{4,8}\b""")

    fun redact(title: String, body: String): Pair<String, Boolean> {
        val combined = "$title $body".lowercase()
        val looksSensitive = sensitiveKeywords.any { combined.contains(it) }
        return if (looksSensitive) {
            val masked = codeDigitsRegex.replace(body, "[REDACTED_CODE]")
            masked to true
        } else {
            body to false
        }
    }
}

/**
 * In-memory, opt-in notification store with default privacy blocklist for sensitive authenticators & system UI.
 */
object NotificationRepository {
    private const val MAX_ITEMS = 40
    private val lock = Any()
    private val items = LinkedHashMap<String, CapturedNotification>()

    private val defaultBlockedPackages = setOf(
        "com.android.systemui",
        "com.google.android.apps.authenticator2",
        "com.authy.authy",
        "com.azure.authenticator",
        "com.bitwarden.desktop",
        "com.x8bit.bitwarden",
        "com.agilebits.onepassword",
        "com.friday.assistant",
        "com.friday.assistant.debug",
    )

    private val customBlockedPackages = LinkedHashSet<String>()

    private val _notifications = MutableStateFlow<List<CapturedNotification>>(emptyList())
    val notifications: StateFlow<List<CapturedNotification>> = _notifications.asStateFlow()

    @Volatile
    var isOptedIn: Boolean = false

    fun setBlockedPackages(packages: Set<String>) {
        synchronized(lock) {
            customBlockedPackages.clear()
            customBlockedPackages.addAll(packages)
        }
    }

    fun recordNotification(
        key: String,
        packageName: String,
        title: String,
        text: String,
        postedAtMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!isOptedIn) return false
        synchronized(lock) {
            if (packageName in defaultBlockedPackages || packageName in customBlockedPackages) {
                return false
            }
            val cleanTitle = title.trim().take(120)
            val cleanBody = text.trim().take(320)
            if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return false
            val (safeBody, redacted) = NotificationRedactor.redact(cleanTitle, cleanBody)

            items[key] = CapturedNotification(
                key = key,
                packageName = packageName,
                title = cleanTitle,
                text = safeBody,
                postedAtMs = postedAtMs,
                wasRedacted = redacted,
            )
            while (items.size > MAX_ITEMS) {
                val oldestKey = items.keys.firstOrNull() ?: break
                items.remove(oldestKey)
            }
            _notifications.value = items.values.sortedByDescending { it.postedAtMs }
            return true
        }
    }

    fun removeNotification(key: String) {
        synchronized(lock) {
            if (items.remove(key) != null) {
                _notifications.value = items.values.sortedByDescending { it.postedAtMs }
            }
        }
    }

    fun clearAll() {
        synchronized(lock) {
            items.clear()
            _notifications.value = emptyList()
        }
    }

    fun summarizeForAssistant(limit: Int = 10): String {
        val current = _notifications.value.take(limit)
        if (current.isEmpty()) {
            return if (!isOptedIn) {
                "Notification access is currently turned off in FRIDAY settings."
            } else {
                "No recent unread notifications captured."
            }
        }
        return buildString {
            appendLine("Recent notifications (${current.size}):")
            current.forEach { n ->
                val appLabel = n.packageName.substringAfterLast('.')
                appendLine("- [$appLabel] ${n.title}: ${n.text}")
            }
        }.trim()
    }
}
