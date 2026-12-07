package kr.ac.cbnu.campusshade.friends

import kr.ac.cbnu.campusshade.MainTab
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime

/**
 * Friend location sharing, the pure Kotlin half (parsing, texts and the rules
 * for when anything runs), so it can be unit tested. Nothing here or anywhere
 * in friends/ runs before the user opts in on the 친구 tab ([FriendAccount]).
 */

/** What POST /api/friends/me gave back; kept in its own SharedPreferences file. */
data class FriendAccount(val userId: String, val token: String, val code: String, val nickname: String)

data class FriendLocation(val lat: Double, val lon: Double, val accuracyM: Double, val updatedAtMs: Long)

data class Friend(
    val userId: String,
    val nickname: String,
    val location: FriendLocation?,
    val sharingUntilMs: Long?,
)

data class FriendRequest(val id: Long, val userId: String, val nickname: String)

data class FriendList(val friends: List<Friend>, val mySharingUntilMs: Long?)

data class FriendRequests(val incoming: List<FriendRequest>, val outgoing: List<FriendRequest>)

object FriendsJson {
    fun account(root: JSONObject): FriendAccount = FriendAccount(
        userId = root.getString("user_id"),
        token = root.getString("token"),
        code = root.getString("code"),
        nickname = root.getString("nickname"),
    )

    fun time(value: String?): Long? =
        value?.takeIf { it.isNotEmpty() && it != "null" }?.let {
            try { OffsetDateTime.parse(it).toInstant().toEpochMilli() } catch (e: RuntimeException) { null }
        }

    private fun JSONObject.optTime(key: String): Long? = if (isNull(key)) null else time(optString(key))

    fun friends(root: JSONObject): FriendList {
        val rows = root.optJSONArray("friends") ?: JSONArray()
        val friends = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val location = row.optJSONObject("location")?.let { loc ->
                val updated = loc.optTime("updated_at")
                if (updated == null) null else FriendLocation(
                    loc.getDouble("lat"), loc.getDouble("lon"), loc.optDouble("accuracy_m", 0.0), updated,
                )
            }
            Friend(row.getString("user_id"), row.getString("nickname"), location, row.optTime("sharing_until"))
        }
        val me = root.optJSONObject("me")
        return FriendList(friends, me?.optTime("sharing_until"))
    }

    fun requests(root: JSONObject): FriendRequests {
        fun list(key: String): List<FriendRequest> {
            val rows = root.optJSONArray(key) ?: return emptyList()
            return (0 until rows.length()).map { i ->
                val row = rows.getJSONObject(i)
                FriendRequest(row.getLong("id"), row.getString("user_id"), row.getString("nickname"))
            }
        }
        return FriendRequests(list("incoming"), list("outgoing"))
    }

    /**
     * Body of PUT /api/friends/location. No share_minutes: the share has no
     * fixed end and the server drops it 10 minutes after the last PUT.
     */
    fun locationBody(lat: Double, lon: Double, accuracyM: Double): String = JSONObject()
        .put("lat", lat).put("lon", lon).put("accuracy_m", accuracyM)
        .toString()

    /**
     * The map layer's points: only friends whose location is fresh at [nowMs].
     * Properties: user_id (to find the friend on a tap) and the nickname label.
     */
    fun geoJson(friends: List<Friend>, nowMs: Long): String {
        val features = JSONArray()
        friends.forEach { friend ->
            val loc = friend.location ?: return@forEach
            if (!FriendsText.isFresh(loc.updatedAtMs, nowMs)) return@forEach
            features.put(
                JSONObject()
                    .put("type", "Feature")
                    .put("id", friend.userId)
                    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(loc.lon).put(loc.lat)))
                    .put("properties", JSONObject().put("user_id", friend.userId).put("nickname", friend.nickname))
            )
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }
}

object FriendsText {
    /** The server forgets a position 10 minutes after its last update. */
    const val FRESH_MS = 10 * 60_000L
    const val NICKNAME_MAX = 20

    fun isFresh(updatedAtMs: Long, nowMs: Long): Boolean = nowMs - updatedAtMs <= FRESH_MS

    /** "방금", "3분 전", "1시간 전" (a clock a little ahead of the server's is "방금"). */
    fun ago(updatedAtMs: Long, nowMs: Long): String {
        val minutes = (nowMs - updatedAtMs) / 60_000L
        return when {
            minutes < 1 -> "방금"
            minutes < 60 -> "${minutes}분 전"
            minutes < 24 * 60 -> "${minutes / 60}시간 전"
            else -> "${minutes / (24 * 60)}일 전"
        }
    }

    /** A friend's line in the list. */
    fun friendStatus(friend: Friend, nowMs: Long): String {
        val loc = friend.location
        return if (loc != null && isFresh(loc.updatedAtMs, nowMs)) "위치 공유 중 · ${ago(loc.updatedAtMs, nowMs)}"
        else "위치 공유 안 함"
    }

    /** Trimmed with inner runs of spaces made one, as the server keeps it; null when not 1–20 characters. */
    fun cleanNickname(input: String): String? {
        val name = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
        return name.takeIf { it.length in 1..NICKNAME_MAX && it.none { c -> Character.isISOControl(c) } }
    }

    /** A typed friend code as the server compares it: no spaces or dashes, upper case. */
    fun cleanCode(input: String): String = input.filterNot { it.isWhitespace() || it == '-' }.uppercase()
}

/**
 * My own sharing, an on/off switch with no end time: while [on], sends only
 * while the app is in the foreground, at most every [SEND_INTERVAL_MS]. Only
 * [on] is kept across restarts; [lastSentMs] is not, so coming back sends at once.
 */
data class ShareState(val on: Boolean = false, val lastSentMs: Long? = null) {
    fun start(): ShareState = ShareState(on = true)

    fun stop(): ShareState = ShareState()

    fun shouldSend(nowMs: Long, foreground: Boolean): Boolean =
        foreground && on && (lastSentMs == null || nowMs - lastSentMs >= SEND_INTERVAL_MS)

    /** A position went out (or was refused for now): the next one waits [SEND_INTERVAL_MS]. */
    fun sent(nowMs: Long): ShareState = copy(lastSentMs = nowMs)

    companion object {
        const val SEND_INTERVAL_MS = 30_000L
    }
}

object FriendPolling {
    const val INTERVAL_MS = 30_000L

    /** GET /api/friends runs only with an ID, in the foreground, on the 지도 or 친구 tab. */
    fun shouldPoll(hasAccount: Boolean, foreground: Boolean, tab: MainTab): Boolean =
        hasAccount && foreground && (tab == MainTab.MAP || tab == MainTab.FRIENDS)

    /** The map layer exists only once a friend shares; after that it is just emptied. */
    fun needsLayer(hasAccount: Boolean, friends: List<Friend>, nowMs: Long): Boolean =
        hasAccount && friends.any { f -> f.location?.let { FriendsText.isFresh(it.updatedAtMs, nowMs) } == true }
}

/** What the 친구 tab shows. */
enum class FriendScreenMode { INTRO, READY }

/** What turning the "내 위치 공유" switch on does before sharing: consent once, then permission if needed, then start. */
enum class ShareStep { ASK_CONSENT, ASK_PERMISSION, START }

object ShareFlow {
    fun next(consented: Boolean, hasPermission: Boolean): ShareStep = when {
        !consented -> ShareStep.ASK_CONSENT
        !hasPermission -> ShareStep.ASK_PERMISSION
        else -> ShareStep.START
    }
}
