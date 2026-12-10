package com.friday.assistant.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.friday.assistant.core.common.DeviceCapabilities
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Real Android device action executor with graceful fallbacks across API 26–36+.
 * Communication actions always open user-visible Android composers (SMS/Dialer/Email) after SecurityPolicy confirmation.
 */
class AndroidDeviceActions(private val context: Context) {
    private var torchEnabled = false

    fun setTimer(seconds: Int, label: String?): Result<String> = runCatching {
        require(seconds in 1..86400) { "Timer duration must be between 1 second and 24 hours." }
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No Clock app was found on this phone to set a timer.")
        val readable = formatDuration(seconds)
        "Opened Clock timer for $readable${if (!label.isNullOrBlank()) " ($label)" else ""}."
    }

    fun setAlarm(hour: Int, minute: Int, label: String?): Result<String> = runCatching {
        require(hour in 0..23 && minute in 0..59) { "Alarm time must be a valid 24-hour clock value." }
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            if (!label.isNullOrBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, label)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No Clock app was found on this phone to set an alarm.")
        String.format("Opened Clock alarm for %02d:%02d%s.", hour, minute, if (!label.isNullOrBlank()) " ($label)" else "")
    }

    fun toggleFlashlight(state: String): Result<String> = runCatching {
        val camMgr = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: throw IllegalStateException("CameraManager is unavailable on this device.")
        val flashCameraId = camMgr.cameraIdList.firstOrNull { id ->
            val chars = camMgr.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: throw IllegalStateException("No flashlight hardware was found on this device.")

        val desired = when (state.lowercase()) {
            "true", "on", "enable" -> true
            "false", "off", "disable" -> false
            else -> !torchEnabled
        }
        camMgr.setTorchMode(flashCameraId, desired)
        torchEnabled = desired
        if (desired) "Flashlight turned ON." else "Flashlight turned OFF."
    }

    fun openAppByName(appName: String): Result<String> = runCatching {
        val query = appName.trim().lowercase()
        require(query.isNotEmpty()) { "App name cannot be empty." }
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull {
            it.loadLabel(pm).toString().equals(query, ignoreCase = true)
        } ?: apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(query)
        } ?: throw IllegalStateException("Couldn't find an installed launcher app matching '$appName'.")

        val pkg = match.activityInfo.packageName
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: throw IllegalStateException("App '${match.loadLabel(pm)}' has no launchable activity.")

        context.startActivity(launch)
        "Launching ${match.loadLabel(pm)}."
    }

    fun draftSms(recipient: String, message: String): Result<String> = runCatching {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("smsto:${Uri.encode(recipient.trim())}")
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No SMS messaging app was found on this phone.")
        "Opened SMS draft to $recipient (ready for you to review and send)."
    }

    fun draftCall(phoneNumber: String): Result<String> = runCatching {
        val clean = phoneNumber.trim()
        require(clean.isNotEmpty()) { "Phone number is empty." }
        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(clean)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No Phone dialer app was found on this device.")
        "Opened phone dialer for $clean (tap Call when ready)."
    }

    fun draftEmail(to: String, subject: String, body: String): Result<String> = runCatching {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")).apply {
            if (to.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(to.trim()))
            if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No email app was found on this phone.")
        "Opened email draft${if (to.isNotBlank()) " to $to" else ""}."
    }

    fun createCalendarEvent(title: String, description: String, startMillis: Long?): Result<String> = runCatching {
        require(title.isNotBlank()) { "Event title cannot be empty." }
        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, title)
            if (description.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, description)
            if (startMillis != null && startMillis > 0L) {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launchIntentSafely(intent, "No Calendar app was found on this phone.")
        "Opened calendar composer for '$title'."
    }

    fun getDeviceStatus(capabilities: DeviceCapabilities): String {
        val now = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy • h:mm a z"))
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val networkStatus = detectNetworkSummary()

        return buildString {
            appendLine("Time: $now")
            appendLine("Device: ${capabilities.manufacturer} ${capabilities.model} (Android ${capabilities.androidRelease}, API ${capabilities.sdkInt})")
            if (pct >= 0) {
                appendLine("Battery: $pct%${if (charging) " (charging)" else ""}")
            }
            appendLine("Network: $networkStatus")
        }.trim()
    }

    private fun detectNetworkSummary(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "Unknown"
        val active = cm.activeNetwork ?: return "Offline"
        val caps = cm.getNetworkCapabilities(active) ?: return "Offline"
        val transports = buildList {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Cellular")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
        }
        return if (transports.isEmpty()) "Connected" else "Online (${transports.joinToString()})"
    }

    private fun launchIntentSafely(intent: Intent, fallbackMessage: String) {
        if (intent.resolveActivity(context.packageManager) == null) {
            throw IllegalStateException(fallbackMessage)
        }
        context.startActivity(intent)
    }

    private fun formatDuration(totalSeconds: Int): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return buildList {
            if (h > 0) add("${h}h")
            if (m > 0) add("${m}m")
            if (s > 0 || isEmpty()) add("${s}s")
        }.joinToString(" ")
    }
}
