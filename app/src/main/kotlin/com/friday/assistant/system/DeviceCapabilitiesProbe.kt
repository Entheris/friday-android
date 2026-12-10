package com.friday.assistant.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.speech.SpeechRecognizer
import androidx.core.content.ContextCompat
import com.friday.assistant.core.common.DeviceCapabilities
import com.friday.assistant.feature.notifications.FridayNotificationListener

/**
 * Runtime hardware, Android API level, and permission detector.
 * Zero assumptions about OEM or Google Play Services—everything is probed dynamically.
 */
object DeviceCapabilitiesProbe {
    fun probe(context: Context, ttsReady: Boolean): DeviceCapabilities {
        val pm = context.packageManager
        val hasMic = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        val hasStt = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        val hasCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        val hasFlash = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
        val hasTelephony = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)

        val hasAudioPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED

        val hasNotifPerm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val hasCoarseLoc = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

        val hasNotifListener = runCatching {
            FridayNotificationListener.isPermissionGranted(context)
        }.getOrDefault(false)

        return DeviceCapabilities(
            sdkInt = Build.VERSION.SDK_INT,
            androidRelease = Build.VERSION.RELEASE ?: "Unknown",
            manufacturer = Build.MANUFACTURER ?: "Unknown",
            model = Build.MODEL ?: "Android",
            hasMicrophone = hasMic,
            hasSpeechRecognizer = hasStt,
            hasTtsEngine = ttsReady,
            hasCamera = hasCamera,
            hasFlashlight = hasFlash,
            hasTelephony = hasTelephony,
            hasRecordAudioPermission = hasAudioPerm,
            hasCameraPermission = hasCameraPerm,
            hasNotificationPermission = hasNotifPerm,
            hasCoarseLocationPermission = hasCoarseLoc,
            hasNotificationListenerAccess = hasNotifListener,
        )
    }
}
