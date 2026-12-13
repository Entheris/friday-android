package com.friday.assistant.device

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

data class ResolvedDeviceLocation(
    val latitude: Double,
    val longitude: Double,
    val cityLabel: String?,
)

/**
 * Pure Android-framework coarse location helper (zero Google Play Services dependency, API 26–37).
 * - Strictly requires user-granted ACCESS_COARSE_LOCATION (returns null cleanly if denied).
 * - Battery-friendly: reuses recent last-known coarse fix first, or fetches a single low-power fix with 6s timeout.
 */
class DeviceLocationProvider(private val context: Context) {

    fun hasLocationPermission(): Boolean {
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    suspend fun getCurrentCoarseLocation(
        reverseGeocodeFallback: (suspend (Double, Double) -> String?)? = null,
    ): ResolvedDeviceLocation? = withContext(Dispatchers.IO) {
        if (!hasLocationPermission()) return@withContext null
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return@withContext null

        val bestLast = findFreshestLastKnownLocation(manager)
        val location = if (bestLast != null && isRecent(bestLast, maxAgeMs = 30 * 60 * 1000L)) {
            bestLast
        } else {
            requestSingleCoarseFix(manager) ?: bestLast
        } ?: return@withContext null

        val localLabel = reverseGeocodeOnDevice(location.latitude, location.longitude)
            ?: runCatching { reverseGeocodeFallback?.invoke(location.latitude, location.longitude) }.getOrNull()

        ResolvedDeviceLocation(
            latitude = location.latitude,
            longitude = location.longitude,
            cityLabel = localLabel?.takeIf { it.isNotBlank() },
        )
    }

    @SuppressLint("MissingPermission")
    private fun findFreshestLastKnownLocation(manager: LocationManager): Location? {
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching {
                if (manager.allProviders.contains(provider)) manager.getLastKnownLocation(provider) else null
            }.getOrNull() ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        return best
    }

    private fun isRecent(location: Location, maxAgeMs: Long): Boolean {
        val age = System.currentTimeMillis() - location.time
        return age in 0..maxAgeMs
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestSingleCoarseFix(manager: LocationManager): Location? {
        val provider = pickActiveProvider(manager) ?: return null
        return withTimeoutOrNull(6_000L) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                suspendCancellableCoroutine { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    runCatching {
                        manager.getCurrentLocation(
                            provider,
                            signal,
                            context.mainExecutor,
                        ) { loc ->
                            if (cont.isActive) cont.resume(loc)
                        }
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } else {
                suspendCancellableCoroutine { cont ->
                    val listener = object : LocationListener {
                        override fun onLocationChanged(loc: Location) {
                            runCatching { manager.removeUpdates(this) }
                            if (cont.isActive) cont.resume(loc)
                        }
                        @Deprecated("Deprecated in Android API 29")
                        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                        override fun onProviderEnabled(provider: String) {}
                        override fun onProviderDisabled(provider: String) {}
                    }
                    cont.invokeOnCancellation { runCatching { manager.removeUpdates(listener) } }
                    runCatching {
                        @Suppress("DEPRECATION")
                        manager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }
    }

    private fun pickActiveProvider(manager: LocationManager): String? {
        val preferred = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }
        return preferred.firstOrNull { provider ->
            runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
        }
    }

    private suspend fun reverseGeocodeOnDevice(lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.ENGLISH)
        return runCatching {
            val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(3_000L) {
                    suspendCancellableCoroutine { cont ->
                        geocoder.getFromLocation(lat, lon, 1) { list ->
                            if (cont.isActive) cont.resume(list.firstOrNull())
                        }
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
            }
            address?.let { formatAddressLabel(it) }
        }.getOrNull()
    }

    companion object {
        fun formatAddressLabel(address: Address): String? {
            val city = address.locality
                ?: address.subAdminArea
                ?: address.adminArea
                ?: return null
            val parts = listOfNotNull(
                city.takeIf { it.isNotBlank() },
                address.adminArea?.takeIf { it.isNotBlank() && !it.equals(city, ignoreCase = true) },
                address.countryName?.takeIf { it.isNotBlank() },
            )
            return parts.joinToString(", ").takeIf { it.isNotBlank() }
        }
    }
}
