package kr.ac.cbnu.campusshade

import android.content.Context
import android.content.SharedPreferences

/** What the user chose on screen, kept across app restarts (SharedPreferences "settings"). */
class AppSettings(context: Context) {
    private val prefs: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The bottom info bar (legend, status, attribution) folded down to its handle. */
    var bottomBarCollapsed: Boolean
        get() = prefs.getBoolean(KEY_BOTTOM_BAR_COLLAPSED, false)
        set(value) = prefs.edit().putBoolean(KEY_BOTTOM_BAR_COLLAPSED, value).apply()

    private companion object {
        const val KEY_BOTTOM_BAR_COLLAPSED = "bottom_bar_collapsed"
    }
}
