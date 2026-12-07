package kr.ac.cbnu.campusshade.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Criteria
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import android.util.Log

/**
 * Debug builds only. Puts the phone's location where adb says, for demo videos:
 *
 *   adb shell appops set kr.ac.cbnu.campusshade android:mock_location allow
 *   adb shell am broadcast -n kr.ac.cbnu.campusshade/.debug.MockLocationReceiver \
 *       --es lat 36.6283 --es lon 127.4590
 *   adb shell am broadcast -n kr.ac.cbnu.campusshade/.debug.MockLocationReceiver --ez stop true
 *
 * Each broadcast sets one fix on the GPS, network and (Android 12+) fused
 * providers; send one every second or two to keep it fresh or to walk a path.
 * "stop" removes the test providers so the real GPS comes back.
 */
class MockLocationReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = buildList {
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        }
        if (intent.getBooleanExtra("stop", false)) {
            providers.forEach { runCatching { manager.removeTestProvider(it) } }
            Log.i(TAG, "mock location off")
            return
        }
        val lat = intent.getStringExtra("lat")?.toDoubleOrNull() ?: return
        val lon = intent.getStringExtra("lon")?.toDoubleOrNull() ?: return
        val bearing = intent.getStringExtra("bearing")?.toFloatOrNull()
        for (provider in providers) {
            try {
                runCatching {
                    manager.addTestProvider(
                        provider, false, false, false, false, true, true, true,
                        Criteria.POWER_LOW, Criteria.ACCURACY_FINE,
                    )
                }
                manager.setTestProviderEnabled(provider, true)
                manager.setTestProviderLocation(provider, Location(provider).apply {
                    latitude = lat
                    longitude = lon
                    accuracy = 4f
                    altitude = 60.0
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    if (bearing != null) this.bearing = bearing
                })
            } catch (e: SecurityException) {
                Log.w(TAG, "not the mock location app: run appops set ... android:mock_location allow", e)
                return
            } catch (e: Exception) {
                Log.w(TAG, "mock $provider failed", e)
            }
        }
        Log.i(TAG, "mock location $lat,$lon")
    }

    private companion object { const val TAG = "MockLocation" }
}
