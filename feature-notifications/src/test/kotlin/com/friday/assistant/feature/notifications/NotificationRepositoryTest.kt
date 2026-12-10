package com.friday.assistant.feature.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NotificationRepositoryTest {

    @Before
    fun setup() {
        NotificationRepository.clearAll()
        NotificationRepository.isOptedIn = false
    }

    @Test
    fun `notifications are ignored when opted out and otp codes are redacted when opted in`() {
        val ignored = NotificationRepository.recordNotification(
            key = "k1",
            packageName = "com.example.chat",
            title = "Alex",
            text = "Hey!",
        )
        assertFalse(ignored)
        assertTrue(NotificationRepository.notifications.value.isEmpty())

        NotificationRepository.isOptedIn = true

        // Blocked authenticator package must be skipped
        val blocked = NotificationRepository.recordNotification(
            key = "k2",
            packageName = "com.google.android.apps.authenticator2",
            title = "Code",
            text = "123456",
        )
        assertFalse(blocked)

        // OTP code inside an SMS notification must be redacted
        val recorded = NotificationRepository.recordNotification(
            key = "k3",
            packageName = "com.example.sms",
            title = "Bank Alert",
            text = "Your verification code is 849201. Do not share.",
        )
        assertTrue(recorded)
        val saved = NotificationRepository.notifications.value.single()
        assertTrue(saved.wasRedacted)
        assertFalse(saved.text.contains("849201"))
        assertTrue(saved.text.contains("[REDACTED_CODE]"))
        assertEquals("Bank Alert", saved.title)
    }
}
