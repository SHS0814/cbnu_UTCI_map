package kr.ac.cbnu.campusshade.friends

import kr.ac.cbnu.campusshade.LngLat
import kr.ac.cbnu.campusshade.RoutePlan

/**
 * A route end set on a friend follows them: each friends poll may move it.
 * Pure Kotlin so it can be unit tested; MainActivity keeps which end follows
 * whom (Place.friendId) and re-requests the route.
 */
object FriendFollow {
    /** Smaller moves (GPS jitter, a step or two) keep the route as it is. */
    const val MIN_MOVE_M = 15.0

    /**
     * Where the end following [friendId], now at [lat], [lon], should go after a
     * poll returned [friends] at [nowMs]; null to leave it. A friend who left
     * the list, stopped sharing or whose spot is stale gives null too, so the
     * end stays at the last point.
     */
    fun nextPoint(friendId: String, lat: Double, lon: Double, friends: List<Friend>, nowMs: Long): FriendLocation? {
        val loc = friends.firstOrNull { it.userId == friendId }?.location ?: return null
        if (!FriendsText.isFresh(loc.updatedAtMs, nowMs)) return null
        return loc.takeIf { shouldMove(lat, lon, it.lat, it.lon) }
    }

    /** True when the friend moved more than [MIN_MOVE_M] from the end's point. */
    fun shouldMove(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Boolean =
        RoutePlan.metres(LngLat(fromLon, fromLat), LngLat(toLon, toLat)) > MIN_MOVE_M
}
