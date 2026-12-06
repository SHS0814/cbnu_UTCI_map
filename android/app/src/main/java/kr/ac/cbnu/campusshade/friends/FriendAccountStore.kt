package kr.ac.cbnu.campusshade.friends

import android.content.Context
import android.content.SharedPreferences

/**
 * The friend ID, the one-time consent and my running share, in their own
 * SharedPreferences file ("friends"), apart from the app settings. Opened
 * only when first needed; "친구 기능 끄기" wipes the whole file.
 */
class FriendAccountStore(private val context: Context) {
    private val prefs: SharedPreferences by lazy { context.getSharedPreferences(FILE, Context.MODE_PRIVATE) }

    var account: FriendAccount?
        get() {
            val id = prefs.getString("user_id", null) ?: return null
            val token = prefs.getString("token", null) ?: return null
            return FriendAccount(id, token, prefs.getString("code", "").orEmpty(), prefs.getString("nickname", "").orEmpty())
        }
        set(value) {
            if (value == null) { prefs.edit().remove("user_id").remove("token").remove("code").remove("nickname").apply(); return }
            prefs.edit()
                .putString("user_id", value.userId)
                .putString("token", value.token)
                .putString("code", value.code)
                .putString("nickname", value.nickname)
                .apply()
        }

    var consented: Boolean
        get() = prefs.getBoolean("share_consent", false)
        set(value) = prefs.edit().putBoolean("share_consent", value).apply()

    var share: ShareState
        get() {
            val until = prefs.getLong("share_until", 0L)
            val minutes = prefs.getInt("share_minutes", 0)
            return if (until > 0 && minutes > 0) ShareState(minutes, until) else ShareState()
        }
        set(value) {
            val edit = prefs.edit()
            if (value.untilMs != null && value.minutes != null) {
                edit.putLong("share_until", value.untilMs).putInt("share_minutes", value.minutes)
            } else {
                edit.remove("share_until").remove("share_minutes")
            }
            edit.apply()
        }

    fun wipe() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val FILE = "friends"
    }
}
