package com.friday.assistant.system

import android.app.SearchManager
import android.content.ActivityNotFoundException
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
import android.provider.MediaStore
import android.provider.Settings
import com.friday.assistant.core.common.DeviceCapabilities
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Real Android device action executor with graceful fallbacks across API 26–36+.
 * Communication actions always open user-visible Android composers (SMS/Dialer/Email) after SecurityPolicy confirmation.
 */
class AndroidDeviceActions(private val context: Context) {
    private var torchEnabled = false
    private val appCacheLock = Any()
    private var cachedLauncherApps: Pair<Long, List<Pair<String, String>>>? = null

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
        val rawClean = appName.trim()
            .trimEnd('.', '!', '?', ',')
            .replace(Regex("""(?i)\s+(?:app|please|for\s+me|now)$"""), "")
            .trim()
        val query = rawClean.lowercase()
        require(query.isNotEmpty()) { "App name cannot be empty." }

        val pm = context.packageManager
        if (query == "settings" || query == "phone settings" || query == "android settings") {
            val intent = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launchIntentSafely(intent, "Could not open Android Settings.")
            return@runCatching "Opening Settings."
        }

        val normalizedQuery = APP_ALIASES[query] ?: query
        val directPkg = DIRECT_PACKAGES[normalizedQuery]
        if (directPkg != null) {
            pm.getLaunchIntentForPackage(directPkg)?.let { launch ->
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                return@runCatching "Launching ${rawClean.replaceFirstChar { it.uppercase() }}."
            }
        }

        val indexedApps = getCachedLauncherApps(pm)
        val match = indexedApps.firstOrNull { (label, _) ->
            label.equals(normalizedQuery, ignoreCase = true)
        } ?: indexedApps.firstOrNull { (label, _) ->
            label.lowercase().startsWith(normalizedQuery)
        } ?: indexedApps.firstOrNull { (label, _) ->
            label.lowercase().contains(normalizedQuery)
        } ?: throw IllegalStateException("Couldn't find an installed app matching '$rawClean'.")

        val (matchedLabel, pkg) = match
        val launch = pm.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: throw IllegalStateException("App '$matchedLabel' has no launchable activity.")

        context.startActivity(launch)
        "Launching $matchedLabel."
    }

    private fun getCachedLauncherApps(pm: android.content.pm.PackageManager): List<Pair<String, String>> {
        val now = System.currentTimeMillis()
        synchronized(appCacheLock) {
            cachedLauncherApps?.let { (ts, apps) ->
                if ((now - ts) < LAUNCHER_CACHE_TTL_MS) return apps
            }
        }
        val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val built = pm.queryIntentActivities(mainIntent, 0).mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
            if (label.isEmpty()) null else (label to pkg)
        }
        synchronized(appCacheLock) {
            cachedLauncherApps = now to built
        }
        return built
    }

    fun playMusic(
        query: String,
        appHint: String = "",
        spotifyTrackId: String? = null,
        resolvedTitle: String? = null,
        resolvedArtist: String? = null,
    ): Result<String> = runCatching {
        val cleanQuery = query.trim().trimEnd('.', '!', '?')
        require(cleanQuery.isNotEmpty()) { "Tell me what song, artist, or playlist you'd like to play." }
        val pm = context.packageManager
        val hintLower = appHint.trim().lowercase()

        val targetPackage = when {
            hintLower.contains("youtube") || hintLower == "yt music" -> "com.google.android.apps.youtube.music"
            hintLower.contains("spotify") -> "com.spotify.music"
            pm.getLaunchIntentForPackage("com.spotify.music") != null -> "com.spotify.music"
            else -> null
        }

        val appLabel = when (targetPackage) {
            "com.spotify.music" -> "Spotify"
            "com.google.android.apps.youtube.music" -> "YouTube Music"
            else -> "your music player"
        }

        // Direct Spotify track autoplay via `spotify:track:<id>:play` (verified live on Android Spotify!)
        if (targetPackage == "com.spotify.music" && !spotifyTrackId.isNullOrBlank()) {
            val directPlayIntent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("spotify:track:${spotifyTrackId.trim()}:play"),
            ).apply {
                setPackage("com.spotify.music")
                putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://${context.packageName}"))
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(directPlayIntent)
                val titleLabel = resolvedTitle?.takeIf { it.isNotBlank() } ?: cleanQuery
                val artistSuffix = resolvedArtist?.takeIf { it.isNotBlank() }?.let { " by $it" }.orEmpty()
                return@runCatching "Now playing \"$titleLabel\"$artistSuffix on Spotify."
            } catch (_: ActivityNotFoundException) {
                // Fall through to search intent
            }
        }

        val bySplit = cleanQuery.split(Regex("(?i)\\s+by\\s+"), limit = 2)
        val songTitle = bySplit[0].trim()
        val songArtist = bySplit.getOrNull(1)?.trim().orEmpty()

        val mediaIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(SearchManager.QUERY, cleanQuery)
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
            putExtra(MediaStore.EXTRA_MEDIA_TITLE, songTitle)
            if (songArtist.isNotEmpty()) putExtra(MediaStore.EXTRA_MEDIA_ARTIST, songArtist)
            if (targetPackage != null) setPackage(targetPackage)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        try {
            context.startActivity(mediaIntent)
            return@runCatching if (targetPackage == "com.spotify.music") {
                "Opened Spotify for \"$cleanQuery\" (exact track wasn't in the instant-play index — tap play if it didn't auto-start)."
            } else {
                "Playing \"$cleanQuery\" on $appLabel."
            }
        } catch (_: ActivityNotFoundException) {
            if (targetPackage == "com.spotify.music") {
                val spotifyUri = Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(cleanQuery)}")).apply {
                    setPackage("com.spotify.music")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                try {
                    context.startActivity(spotifyUri)
                    return@runCatching "Opened Spotify search for \"$cleanQuery\"."
                } catch (_: ActivityNotFoundException) {
                    // Fall through to generic music intent
                }
            }

            val genericIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(SearchManager.QUERY, cleanQuery)
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Media.ENTRY_CONTENT_TYPE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchIntentSafely(
                genericIntent,
                "Couldn't find Spotify or a compatible music player app on this phone to play \"$cleanQuery\".",
            )
            "Searching music apps to play \"$cleanQuery\"."
        }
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
        // On Android 11+ (API 30+), directly starting the activity and catching ActivityNotFoundException
        // is the official best practice so package-visibility filtering never falsely rejects installed apps.
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            throw IllegalStateException(fallbackMessage)
        }
    }

    companion object {
        private const val LAUNCHER_CACHE_TTL_MS = 5 * 60 * 1000L

        private val APP_ALIASES = mapOf(
            "yt" to "youtube",
            "ig" to "instagram",
            "insta" to "instagram",
            "fb" to "facebook",
            "msg" to "messenger",
            "wa" to "whatsapp",
            "tg" to "telegram",
            "yt music" to "youtube music",
            "gmaps" to "maps",
            "google maps" to "maps",
            "calc" to "calculator",
            "twitter" to "x",
            "tt" to "tiktok",
            "paymaya" to "maya",
        )

        private val DIRECT_PACKAGES = mapOf(
            "spotify" to "com.spotify.music",
            "youtube music" to "com.google.android.apps.youtube.music",
            "youtube" to "com.google.android.youtube",
            "chrome" to "com.android.chrome",
            "instagram" to "com.instagram.android",
            "facebook" to "com.facebook.katana",
            "messenger" to "com.facebook.orca",
            "whatsapp" to "com.whatsapp",
            "viber" to "com.viber.voip",
            "telegram" to "org.telegram.messenger",
            "tiktok" to "com.zhiliaoapp.musically",
            "discord" to "com.discord",
            "twitch" to "tv.twitch.android.app",
            "netflix" to "com.netflix.mediaclient",
            "reddit" to "com.reddit.frontpage",
            "x" to "com.twitter.android",
            "gmail" to "com.google.android.gm",
            "maps" to "com.google.android.apps.maps",
            "gcash" to "com.globe.gcash.android",
            "maya" to "com.paymaya",
            "grab" to "com.grabtaxi.passenger",
            "shopee" to "com.shopee.ph",
            "lazada" to "com.lazada.android",
            "steam" to "com.valvesoftware.android.steam.community",
        )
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
