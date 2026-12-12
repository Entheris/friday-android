package com.friday.assistant.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs
import com.friday.assistant.core.common.LiveTelemetrySnapshot

/**
 * Real, zero-permission Android device telemetry collector (API 26+ safe with graceful fallbacks).
 * Reads live battery charge/temperature, RAM availability, internal storage headroom, and network transport.
 */
object DeviceTelemetryProbe {
    fun capture(
        context: Context,
        lastResponseLatencyMs: Long = 0L,
        verifiedChecksSessionCount: Int = 0,
    ): LiveTelemetrySnapshot {
        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = if (rawTemp > 0) rawTemp / 10f else 0f

        val (availRamGb, totalRamGb) = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            val gb = 1024f * 1024f * 1024f
            (memInfo.availMem / gb) to (memInfo.totalMem / gb)
        }.getOrDefault(0f to 0f)

        val (freeStorageGb, totalStorageGb) = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val gb = 1024f * 1024f * 1024f
            (stat.availableBytes / gb) to (stat.totalBytes / gb)
        }.getOrDefault(0f to 0f)

        val (netLabel, isOnline) = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val active = cm?.activeNetwork
            val caps = active?.let { cm.getNetworkCapabilities(it) }
            when {
                caps == null -> "Offline" to false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi" to true
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular" to true
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet" to true
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN" to true
                else -> "Online" to true
            }
        }.getOrDefault("Unknown" to false)

        return LiveTelemetrySnapshot(
            batteryPercent = batteryPct,
            isCharging = isCharging,
            batteryTempC = tempC,
            networkLabel = netLabel,
            isNetworkOnline = isOnline,
            availableRamGb = availRamGb,
            totalRamGb = totalRamGb,
            freeStorageGb = freeStorageGb,
            totalStorageGb = totalStorageGb,
            lastResponseLatencyMs = lastResponseLatencyMs,
            verifiedChecksSessionCount = verifiedChecksSessionCount,
            capturedAtMs = System.currentTimeMillis(),
        )
    }
}
