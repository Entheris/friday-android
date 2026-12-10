package com.friday.assistant.core.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCapabilitiesAndDiagnosticsTest {

    @Test
    fun `diagnostic store redacts api keys and bearer tokens`() {
        val store = DiagnosticStore(maxEntries = 10)
        store.error(
            "Test",
            "Request failed with AIzaSyAbCdEfGhIjKlMnOpQrStUvWxYz12345 and Bearer eyJhbGciOiJIUzI1NiJ9.abc.def and sk-proj1234567890abcdef",
        )
        val msg = store.events.value.single().message
        assertFalse(msg.contains("AIzaSy"))
        assertFalse(msg.contains("eyJhbGci"))
        assertFalse(msg.contains("sk-proj"))
        assertTrue(msg.contains("[REDACTED]"))
    }

    @Test
    fun `device capabilities adapt cleanly across API 26 and API 34+`() {
        val oreoTablet = DeviceCapabilities(
            sdkInt = 26,
            androidRelease = "8.0",
            manufacturer = "Generic",
            model = "Tab",
            hasMicrophone = true,
            hasSpeechRecognizer = false,
            hasTtsEngine = false,
            hasCamera = false,
            hasFlashlight = false,
            hasTelephony = false,
        )
        assertFalse(oreoTablet.supportsPostNotificationsRuntimePermission)
        assertFalse(oreoTablet.requiresMediaProjectionForegroundType)
        assertFalse(oreoTablet.enforcesSingleUseMediaProjectionToken)
        assertFalse(oreoTablet.isAvailable(CapabilityKey.SPEECH_RECOGNIZER))
        assertFalse(oreoTablet.isAvailable(CapabilityKey.FLASHLIGHT))
        assertFalse(oreoTablet.isAvailable(CapabilityKey.TELEPHONY))
        assertTrue(oreoTablet.unavailableReason(CapabilityKey.SPEECH_RECOGNIZER).contains("SpeechRecognizer"))

        val modernXiaomi = DeviceCapabilities.genericFallback(sdkInt = 36).copy(manufacturer = "Xiaomi")
        assertTrue(modernXiaomi.supportsPostNotificationsRuntimePermission)
        assertTrue(modernXiaomi.requiresMediaProjectionForegroundType)
        assertTrue(modernXiaomi.enforcesSingleUseMediaProjectionToken)
        assertTrue(modernXiaomi.isAggressiveBackgroundKillerOem)
        assertNotNull(modernXiaomi.oemAdvisory())
        assertEquals(36, modernXiaomi.sdkInt)
    }
}
