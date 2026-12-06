package kr.ac.cbnu.campusshade.ble

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * The phone's position for opensrc uploads, ported from the verified app's
 * LocationTracker.java: GPS and network updates every second, and only a fix
 * younger than 30 s and better than 100 m counts. No fix means the opensrc
 * reading is not sent; a fixed fallback coordinate is never used.
 * Runs only while BLE collection scans and opensrc uploads are configured.
 */
class PhoneLocation(private val context: Context) : LocationListener {
    companion object {
        private const val MIN_TIME_MS = 1_000L
        const val MAX_AGE_MS = 30_000L
        const val MAX_ACCURACY_M = 100f
    }

    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    @Volatile private var latest: Location? = null
    private var running = false

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start() {
        if (running || manager == null || !hasPermission()) return
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (provider !in manager.allProviders) continue
            try {
                offer(manager.getLastKnownLocation(provider))
                manager.requestLocationUpdates(provider, MIN_TIME_MS, 0f, this, Looper.getMainLooper())
                running = true
            } catch (_: SecurityException) {
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    fun stop() {
        if (running) manager?.removeUpdates(this)
        running = false
    }

    /** A fix from the last 30 s, or null. */
    fun current(): Location? = latest?.takeIf { ageMs(it) <= MAX_AGE_MS }

    override fun onLocationChanged(location: Location) = offer(location)

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private fun ageMs(location: Location) =
        (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000L

    private fun offer(location: Location?) {
        if (location == null || (location.hasAccuracy() && location.accuracy > MAX_ACCURACY_M)) return
        val previous = latest
        // Same provider: always take the newer fix. Different provider: within 5 s keep the more accurate.
        if (previous == null ||
            (location.provider != null && location.provider == previous.provider && location.time >= previous.time) ||
            location.time - previous.time > 5_000L ||
            location.accuracy <= previous.accuracy
        ) {
            latest = location
        }
    }
}
