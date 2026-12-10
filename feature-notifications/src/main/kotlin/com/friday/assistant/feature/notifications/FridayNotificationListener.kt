package com.friday.assistant.feature.notifications

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Opt-in NotificationListenerService.
 * Collects notifications only when the user enables both Android Notification Access and FRIDAY's opt-in toggle.
 */
class FridayNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (!NotificationRepository.isOptedIn) return
        runCatching {
            activeNotifications?.forEach { capture(it) }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || !NotificationRepository.isOptedIn) return
        capture(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        NotificationRepository.removeNotification(sbn.key)
    }

    private fun capture(sbn: StatusBarNotification) {
        if (sbn.isOngoing) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        NotificationRepository.recordNotification(
            key = sbn.key,
            packageName = sbn.packageName.orEmpty(),
            title = title,
            text = text,
            postedAtMs = sbn.postTime,
        )
    }

    companion object {
        fun isPermissionGranted(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            val expected = ComponentName(context, FridayNotificationListener::class.java).flattenToString()
            return enabledListeners.split(':').any {
                it.equals(expected, ignoreCase = true) || it.contains(context.packageName)
            }
        }
    }
}
