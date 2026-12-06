package kr.ac.cbnu.campusshade

import android.content.Context
import android.content.SharedPreferences

/**
 * What the user chose in the settings menu and on screen, kept across app
 * restarts (SharedPreferences "settings"). Defaults are the first-run screen.
 */
class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    init {
        // 아래 정보 바와 그 접기 설정은 없어졌다 (아래 탭으로 바뀜).
        if (prefs.contains("bottom_bar_collapsed")) prefs.edit().remove("bottom_bar_collapsed").apply()
    }

    var is3d: Boolean by flag("view_3d", true)
    var satellite: Boolean by flag("base_satellite", true)
    /** Felt temperature heatmap; false shows shadows instead. */
    var heatmap: Boolean by flag("layer_heatmap", true)
    var wind: Boolean by flag("wind_arrows", false)
    var sensors: Boolean by flag("sensor_sites", true)
    /** Friends' dots on the map (only offered once the friend feature is on). */
    var friendsOnMap: Boolean by flag("friend_locations", true)
    /** Phone BLE collection was on; BleCollector itself forgets it when the app stops. */
    var bleCollect: Boolean by flag("ble_collect", false)

    private fun flag(key: String, default: Boolean) = object : kotlin.properties.ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) = prefs.getBoolean(key, default)
        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: Boolean) =
            prefs.edit().putBoolean(key, value).apply()
    }
}
