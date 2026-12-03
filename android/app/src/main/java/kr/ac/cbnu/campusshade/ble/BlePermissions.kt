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
 * BLUETOOTH_CONNECT is not needed: nothing connects, and the local name comes
 * from the scan record rather than BluetoothDevice.getName().
 */
object BlePermissions {
    fun required(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    fun missing(context: Context): List<String> = required().filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    /** Android 11 and lower return no scan results while location services are off. */
    fun locationServicesNeededButOff(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return false
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return !LocationManagerCompat.isLocationEnabled(manager)
    }
}
