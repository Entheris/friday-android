package com.friday.assistant.core.common

import kotlinx.serialization.Serializable

enum class CapabilityKey {
    MICROPHONE,
    SPEECH_RECOGNIZER,
    TTS_ENGINE,
    CAMERA,
    FLASHLIGHT,
    TELEPHONY,
    SCREEN_CAPTURE,
    NOTIFICATION_LISTENER,
}

@Serializable
data class DeviceCapabilities(
    val sdkInt: Int,
    val androidRelease: String,
    val manufacturer: String,
    val model: String,
    val hasMicrophone: Boolean,
    val hasSpeechRecognizer: Boolean,
    val hasTtsEngine: Boolean,
    val hasCamera: Boolean,
    val hasFlashlight: Boolean,
    val hasTelephony: Boolean,
    val hasRecordAudioPermission: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val hasCoarseLocationPermission: Boolean = false,
    val hasNotificationListenerAccess: Boolean = false,
) {
    val supportsPostNotificationsRuntimePermission: Boolean
        get() = sdkInt >= 33

    val requiresMediaProjectionForegroundType: Boolean
        get() = sdkInt >= 29

    val enforcesSingleUseMediaProjectionToken: Boolean
        get() = sdkInt >= 34

    val requiresAndroid14ForegroundServicePermission: Boolean
        get() = sdkInt >= 34

    val isAggressiveBackgroundKillerOem: Boolean
        get() {
            val m = manufacturer.lowercase()
            return m.contains("xiaomi") ||
                m.contains("redmi") ||
                m.contains("poco") ||
                m.contains("huawei") ||
                m.contains("honor") ||
                m.contains("oppo") ||
                m.contains("realme") ||
                m.contains("oneplus") ||
                m.contains("vivo") ||
                m.contains("samsung")
        }

    fun isAvailable(capability: CapabilityKey): Boolean = when (capability) {
        CapabilityKey.MICROPHONE -> hasMicrophone
        CapabilityKey.SPEECH_RECOGNIZER -> hasMicrophone && hasSpeechRecognizer
        CapabilityKey.TTS_ENGINE -> hasTtsEngine
        CapabilityKey.CAMERA -> hasCamera
        CapabilityKey.FLASHLIGHT -> hasFlashlight
        CapabilityKey.TELEPHONY -> hasTelephony
        CapabilityKey.SCREEN_CAPTURE -> sdkInt >= 26
        CapabilityKey.NOTIFICATION_LISTENER -> hasNotificationListenerAccess
    }

    fun unavailableReason(capability: CapabilityKey): String = when (capability) {
        CapabilityKey.MICROPHONE -> "This device does not report a microphone."
        CapabilityKey.SPEECH_RECOGNIZER -> if (!hasMicrophone) {
            "This device does not report a microphone."
        } else {
            "No Android SpeechRecognizer service is installed on this phone. You can still type to FRIDAY or install a speech service."
        }
        CapabilityKey.TTS_ENGINE -> "No Text-to-Speech engine is available on this phone. FRIDAY will respond with on-screen HUD captions."
        CapabilityKey.CAMERA -> "No camera hardware was detected on this device."
        CapabilityKey.FLASHLIGHT -> "No camera flash hardware was detected on this device."
        CapabilityKey.TELEPHONY -> "This device does not support phone calling/SMS telephony."
        CapabilityKey.SCREEN_CAPTURE -> "Screen capture requires Android 8.0 (API 26) or newer."
        CapabilityKey.NOTIFICATION_LISTENER -> "Notification access is not enabled. Opt in under Settings to let FRIDAY read notifications."
    }

    fun summaryForPrompt(): String = buildString {
        appendLine("Device: $manufacturer $model (Android $androidRelease, API $sdkInt)")
        appendLine("Capabilities: mic=$hasMicrophone, stt=$hasSpeechRecognizer, tts=$hasTtsEngine, camera=$hasCamera, flash=$hasFlashlight, telephony=$hasTelephony")
        appendLine("Permissions: audio=$hasRecordAudioPermission, camera=$hasCameraPermission, notifications=$hasNotificationPermission, notifListener=$hasNotificationListenerAccess")
    }.trim()

    fun oemAdvisory(): String? {
        if (!isAggressiveBackgroundKillerOem) return null
        return "$manufacturer devices often restrict background foreground services. If wake-word or screen capture pauses in the background, set FRIDAY battery usage to Unrestricted in Android Settings."
    }

    companion object {
        fun genericFallback(sdkInt: Int = 34): DeviceCapabilities = DeviceCapabilities(
            sdkInt = sdkInt,
            androidRelease = "14",
            manufacturer = "Generic",
            model = "Android",
            hasMicrophone = true,
            hasSpeechRecognizer = true,
            hasTtsEngine = true,
            hasCamera = true,
            hasFlashlight = true,
            hasTelephony = true,
            hasRecordAudioPermission = true,
            hasCameraPermission = true,
            hasNotificationPermission = true,
            hasCoarseLocationPermission = false,
            hasNotificationListenerAccess = false,
        )
    }
}
