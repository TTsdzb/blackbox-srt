package io.blackbox.srt.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class LocationSnapshot(
    val hasFix: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitude: Double = 0.0,
    val accuracyMeters: Float = 0f,
    val speedMps: Float = 0f,
    val provider: String = "",
    val fixTimeMillis: Long = 0L,
    val statusMessage: String = "ACQUIRING"
)

/**
 * Zero-GMS location tracker using Android's [LocationManager] directly.
 * Uses FUSED_PROVIDER (API 31+), GPS_PROVIDER, and NETWORK_PROVIDER fallback.
 */
class LocationTracker(private val context: Context) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private val _location = MutableStateFlow(LocationSnapshot())
    val location: StateFlow<LocationSnapshot> = _location.asStateFlow()

    @Volatile
    private var started = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(loc: Location) {
            updateIfBetter(loc)
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        override fun onProviderEnabled(provider: String) {}

        override fun onProviderDisabled(provider: String) {
            if (!_location.value.hasFix) {
                _location.value = _location.value.copy(statusMessage = "PROVIDER_DISABLED")
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (started) return
        val lm = locationManager ?: run {
            _location.value = LocationSnapshot(statusMessage = "NO_LOCATION_SERVICE")
            return
        }

        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }

        var registeredAny = false
        for (provider in providers) {
            val enabled = runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)
            if (!enabled) continue

            runCatching {
                lm.getLastKnownLocation(provider)?.let { updateIfBetter(it) }
                lm.requestLocationUpdates(
                    provider,
                    1_000L,
                    0f,
                    listener,
                    Looper.getMainLooper()
                )
                registeredAny = true
            }
        }

        started = registeredAny
        if (!registeredAny) {
            _location.value = LocationSnapshot(statusMessage = "NO_PERMISSION_OR_GPS_OFF")
        }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching {
            locationManager?.removeUpdates(listener)
        }
    }

    private fun updateIfBetter(candidate: Location) {
        val current = _location.value
        val candidateAge = candidate.time
        val isMuchNewer = candidateAge - current.fixTimeMillis > 8_000L
        val isMoreAccurate = !current.hasFix ||
            (candidate.hasAccuracy() && candidate.accuracy <= current.accuracyMeters + 5f)
        val isGpsUpgrade = candidate.provider == LocationManager.GPS_PROVIDER &&
            current.provider != LocationManager.GPS_PROVIDER

        if (!current.hasFix || isMuchNewer || isMoreAccurate || isGpsUpgrade) {
            _location.value = LocationSnapshot(
                hasFix = true,
                latitude = candidate.latitude,
                longitude = candidate.longitude,
                altitude = if (candidate.hasAltitude()) candidate.altitude else 0.0,
                accuracyMeters = if (candidate.hasAccuracy()) candidate.accuracy else 0f,
                speedMps = if (candidate.hasSpeed()) candidate.speed else 0f,
                provider = candidate.provider ?: "unknown",
                fixTimeMillis = candidate.time,
                statusMessage = "OK"
            )
        }
    }
}
