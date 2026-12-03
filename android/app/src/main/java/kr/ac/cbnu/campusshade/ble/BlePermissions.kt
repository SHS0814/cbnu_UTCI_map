package kr.ac.cbnu.campusshade.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat

/**
 * Runtime permissions a BLE scan needs. Android 12+ asks for BLUETOOTH_SCAN,
 * declared with neverForLocation because the packets are never used to locate
 * the phone. Android 11 and lower can only scan with ACCESS_FINE_LOCATION.
 * The opensrc upload's GPS position comes from LocationManager, not from the
 * scan, so neverForLocation still holds. BLUETOOTH_CONNECT is not needed: nothing connects, and the local name comes
 * from the scan record rather than BluetoothDevice.getName().
 */
object BlePermissions {
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun missing(context: Context): List<String> = required().filter { !granted(context, it) }

    /**
     * Asked for alongside [required] but not needed to scan: the phone's GPS
     * position for opensrc uploads, when the build has a team key. On 11 and
     * lower fine location is already required.
     */
    fun optional(): Array<String> =
        if (BleCollector.opensrcUploadConfigured && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            emptyArray()
        }

    fun missingOptional(context: Context): List<String> = optional().filter { !granted(context, it) }

    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Android 11 and lower return no scan results while location services are off. */
    fun locationServicesNeededButOff(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return !LocationManagerCompat.isLocationEnabled(manager)
    }
}
