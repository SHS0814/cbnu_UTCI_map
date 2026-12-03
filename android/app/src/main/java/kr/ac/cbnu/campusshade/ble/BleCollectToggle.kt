package kr.ac.cbnu.campusshade.ble

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kr.ac.cbnu.campusshade.R

/**
 * What an on/off switch for BLE collection calls. Explains why the permission
 * is needed, asks for it at the moment the user turns collection on, and
 * points to the settings when permission is refused or Bluetooth is off.
 *
 * Create it while the activity is being created (a property initializer or
 * onCreate), because it registers a permission launcher:
 *
 *     private val bleToggle = BleCollectToggle(this) { on -> bleSwitch.isChecked = on }
 *     bleSwitch.setOnCheckedChangeListener { _, on -> if (on) bleToggle.turnOn() else bleToggle.turnOff() }
 *
 * [onResult] says whether collection ended up on, so the switch can flip back.
 */
class BleCollectToggle(
    private val activity: ComponentActivity,
    private val onResult: (on: Boolean) -> Unit = {},
) {
    // Lazy: the activity has no context yet while its properties are initialised.
    private val collector by lazy { BleCollector.get(activity) }

    private val launcher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // Only the scan permission decides; a refused location just leaves opensrc unsent.
        if (BlePermissions.missing(activity).isEmpty()) startCollecting() else denied()
    }

    val isOn: Boolean get() = collector.isEnabled

    fun turnOn() {
        val missing = BlePermissions.missing(activity) + BlePermissions.missingOptional(activity)
        if (missing.isEmpty()) return startCollecting()
        val why = if (BleCollector.opensrcUploadConfigured) R.string.ble_permission_why_opensrc else R.string.ble_permission_why
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.ble_permission_title)
            .setMessage(why)
            .setPositiveButton(R.string.ble_permission_continue) { _, _ -> launcher.launch(missing.toTypedArray()) }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onResult(false) }
            .setOnCancelListener { onResult(false) }
            .show()
    }

    fun turnOff() {
        collector.stop()
        onResult(false)
    }

    private fun startCollecting() {
        collector.start()
        onResult(true)
        when (collector.status.state) {
            BleStatus.State.BLUETOOTH_OFF ->
                offerSettings(R.string.ble_bluetooth_off, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            BleStatus.State.LOCATION_OFF ->
                offerSettings(R.string.ble_location_off, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            BleStatus.State.UNSUPPORTED -> {
                collector.stop()
                onResult(false)
                MaterialAlertDialogBuilder(activity)
                    .setMessage(R.string.ble_unsupported)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            else -> Unit
        }
    }

    /** Collection stays on and starts by itself once the user switches it on. */
    private fun offerSettings(message: Int, intent: Intent) {
        MaterialAlertDialogBuilder(activity)
            .setMessage(message)
            .setPositiveButton(R.string.ble_open_settings) { _, _ -> open(intent) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun denied() {
        onResult(false)
        // No rationale to show any more means "don't ask again": only Settings can grant it now.
        val permanently = BlePermissions.missing(activity).none {
            ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
        val builder = MaterialAlertDialogBuilder(activity)
            .setMessage(R.string.ble_permission_denied)
            .setNegativeButton(android.R.string.ok, null)
        if (permanently) {
            builder.setPositiveButton(R.string.ble_open_settings) { _, _ ->
                open(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                        .setData(Uri.fromParts("package", activity.packageName, null)),
                )
            }
        }
        builder.show()
    }

    private fun open(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            activity.startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }
}
