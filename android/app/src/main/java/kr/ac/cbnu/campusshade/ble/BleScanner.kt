package kr.ac.cbnu.campusshade.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.os.ParcelUuid

/**
 * A low-power BLE scan for advertisements carrying the Environmental Sensing
 * service (0x181A), either in the service UUID list or as service data.
 * The caller checks permissions before [start].
 */
class BleScanner(
    private val adapter: BluetoothAdapter,
    private val onAdvert: (localName: String?, mac: String, serviceData: ByteArray?, rssi: Int) -> Unit,
    private val onFailed: (errorCode: Int) -> Unit,
) {
    companion object {
        val ENVIRONMENTAL_SENSING: ParcelUuid = ParcelUuid.fromString("0000181a-0000-1000-8000-00805f9b34fb")
    }

    private var running = false

    private val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)

        override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)

        override fun onScanFailed(errorCode: Int) {
            running = false
            onFailed(errorCode)
        }
    }

    private fun handle(result: ScanResult) {
        val record = result.scanRecord
        onAdvert(
            record?.deviceName,
            result.device.address.uppercase(),
            record?.getServiceData(ENVIRONMENTAL_SENSING),
            result.rssi,
        )
    }

    val isRunning: Boolean get() = running

    /** False when the system has no LE scanner right now (Bluetooth off). */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        val scanner = adapter.bluetoothLeScanner ?: return false
        // Filters are OR-ed: the UUID list, or any service data under 0x181A.
        val filters = listOf(
            ScanFilter.Builder().setServiceUuid(ENVIRONMENTAL_SENSING).build(),
            ScanFilter.Builder().setServiceData(ENVIRONMENTAL_SENSING, ByteArray(0)).build(),
        )
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .setReportDelay(0)
            .build()
        scanner.startScan(filters, settings, callback)
        running = true
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        if (!running) return
        running = false
        try {
            adapter.bluetoothLeScanner?.stopScan(callback)
        } catch (_: IllegalStateException) {
            // Bluetooth went off underneath us; the scan is gone either way.
        } catch (_: SecurityException) {
            // The permission was revoked while scanning.
        }
    }
}
