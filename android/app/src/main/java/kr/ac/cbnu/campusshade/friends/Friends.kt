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

    /** Body of PUT /api/friends/location. */
    fun locationBody(lat: Double, lon: Double, accuracyM: Double, shareMinutes: Int): String = JSONObject()
        .put("lat", lat).put("lon", lon).put("accuracy_m", accuracyM).put("share_minutes", shareMinutes)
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
    val SHARE_CHOICES = listOf(30, 60, 180)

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

    /** "30분", "1시간", "3시간" for the duration buttons. */
    fun duration(minutes: Int): String = when {
        minutes % 60 == 0 -> "${minutes / 60}시간"
        minutes > 60 -> "${minutes / 60}시간 ${minutes % 60}분"
        else -> "${minutes}분"
    }

    /** What is left of a share: "1시간 5분 남음", "25분 남음", "1분 남음" (rounded up), or null once over. */
    fun remaining(untilMs: Long, nowMs: Long): String? {
        val left = untilMs - nowMs
        if (left <= 0) return null
        val minutes = ((left + 59_999) / 60_000L).toInt()
        val text = if (minutes >= 60) {
            if (minutes % 60 == 0) "${minutes / 60}시간" else "${minutes / 60}시간 ${minutes % 60}분"
        } else {
            "${minutes}분"
        }
        return "$text 남음"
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
 * My own sharing: off, or on until [untilMs] with [minutes] as chosen. Sends
 * only while the app is in the foreground, at most every [SEND_INTERVAL_MS].
 */
data class ShareState(val minutes: Int? = null, val untilMs: Long? = null, val lastSentMs: Long? = null) {
    fun isOn(nowMs: Long): Boolean = untilMs != null && nowMs < untilMs

    fun start(minutes: Int, nowMs: Long): ShareState = ShareState(minutes, nowMs + minutes * 60_000L, null)

    fun stop(): ShareState = ShareState()

    /** Past its end: off. */
    fun expire(nowMs: Long): ShareState = if (untilMs != null && !isOn(nowMs)) stop() else this

    fun shouldSend(nowMs: Long, foreground: Boolean): Boolean =
        foreground && isOn(nowMs) && (lastSentMs == null || nowMs - lastSentMs >= SEND_INTERVAL_MS)

    /** A position went out. The share never ends later than chosen here, whatever the server says. */
    fun sent(nowMs: Long, serverUntilMs: Long?): ShareState =
        copy(lastSentMs = nowMs, untilMs = listOfNotNull(untilMs, serverUntilMs).minOrNull())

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

/** What the "내 위치 공유" button does before sharing: consent once, then permission if needed, then start. */
enum class ShareStep { ASK_CONSENT, ASK_PERMISSION, START }

object ShareFlow {
    fun next(consented: Boolean, hasPermission: Boolean): ShareStep = when {
        !consented -> ShareStep.ASK_CONSENT
        !hasPermission -> ShareStep.ASK_PERMISSION
        else -> ShareStep.START
    }
}
