package kr.ac.cbnu.campusshade.friends

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FriendFollowTest {
    private val now = 1_800_000_000_000L
    private val lat = 36.6285
    private val lon = 127.4570
    // 위도 1e-4도 ≈ 11.1 m
    private fun friend(id: String = "u1", dLat: Double = 0.0, updated: Long = now - 30_000, shared: Boolean = true) =
        Friend(id, "민지", if (shared) FriendLocation(lat + dLat, lon, 10.0, updated) else null, null)

    @Test fun smallMovesAreJitter() {
        assertFalse(FriendFollow.shouldMove(lat, lon, lat, lon))
        assertFalse(FriendFollow.shouldMove(lat, lon, lat + 1e-4, lon)) // ~11 m
        assertTrue(FriendFollow.shouldMove(lat, lon, lat + 2e-4, lon)) // ~22 m
    }

    @Test fun aFriendWhoMovedFarEnoughMovesTheEnd() {
        val next = FriendFollow.nextPoint("u1", lat, lon, listOf(friend(dLat = 3e-4)), now)
        assertEquals(lat + 3e-4, next!!.lat, 1e-9)
        assertEquals(lon, next.lon, 1e-9)
    }

    @Test fun aFriendWhoBarelyMovedLeavesTheEnd() {
        assertNull(FriendFollow.nextPoint("u1", lat, lon, listOf(friend(dLat = 1e-4)), now))
    }

    @Test fun aFriendWhoLeftOrStoppedSharingLeavesTheEndAtTheLastPoint() {
        assertNull(FriendFollow.nextPoint("u1", lat, lon, emptyList(), now))
        assertNull(FriendFollow.nextPoint("u1", lat, lon, listOf(friend(id = "other", dLat = 1e-2)), now))
        assertNull(FriendFollow.nextPoint("u1", lat, lon, listOf(friend(dLat = 1e-2, shared = false)), now))
    }

    @Test fun aStaleSpotIsNotFollowed() {
        val old = now - FriendsText.FRESH_MS - 1
        assertNull(FriendFollow.nextPoint("u1", lat, lon, listOf(friend(dLat = 1e-2, updated = old)), now))
    }
}
