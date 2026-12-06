package kr.ac.cbnu.campusshade.friends

import kr.ac.cbnu.campusshade.MainTab
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.OffsetDateTime

class FriendsTest {
    private fun ms(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    private val noon = ms("2026-10-01T12:00:00+00:00")

    @Test fun parsesTheAccountOnce() {
        val account = FriendsJson.account(JSONObject("""{"user_id":"u1","nickname":"민지","code":"ABC234","token":"t0k"}"""))
        assertEquals(FriendAccount("u1", "t0k", "ABC234", "민지"), account)
    }

    @Test fun parsesFriendsWithAndWithoutLocation() {
        val body = JSONObject(
            """
            {"friends": [
              {"user_id": "a", "nickname": "A", "location": {"lat": 36.6, "lon": 127.4, "accuracy_m": 12.5,
               "updated_at": "2026-10-01T12:00:00+00:00"}, "sharing_until": "2026-10-01T12:30:00+00:00"},
              {"user_id": "b", "nickname": "B", "location": null, "sharing_until": null}
            ], "me": {"sharing_until": null}}
            """
        )
        val list = FriendsJson.friends(body)
        assertEquals(2, list.friends.size)
        assertEquals(FriendLocation(36.6, 127.4, 12.5, noon), list.friends[0].location)
        assertEquals(ms("2026-10-01T12:30:00+00:00"), list.friends[0].sharingUntilMs)
        assertNull(list.friends[1].location)
        assertNull(list.friends[1].sharingUntilMs)
        assertNull(list.mySharingUntilMs)
    }

    @Test fun parsesRequests() {
        val body = JSONObject("""{"incoming":[{"id":3,"user_id":"a","nickname":"A","created_at":"2026-10-01T12:00:00+00:00"}],"outgoing":[]}""")
        val requests = FriendsJson.requests(body)
        assertEquals(listOf(FriendRequest(3, "a", "A")), requests.incoming)
        assertTrue(requests.outgoing.isEmpty())
    }

    @Test fun locationBodyHasNoShareMinutes() {
        // Without share_minutes the server keeps the share open while PUTs keep coming.
        val body = JSONObject(FriendsJson.locationBody(36.6, 127.4, 8.0))
        assertEquals(setOf("lat", "lon", "accuracy_m"), body.keys().asSequence().toSet())
        assertEquals(36.6, body.getDouble("lat"), 0.0)
    }

    @Test fun mapPointsOnlyForFreshLocationsAndNamesAreEscaped() {
        val fresh = Friend("a", "따옴표\"이름", FriendLocation(36.6, 127.4, 5.0, noon), null)
        val old = Friend("b", "B", FriendLocation(36.6, 127.4, 5.0, noon - 11 * 60_000), null)
        val none = Friend("c", "C", null, null)
        val geo = JSONObject(FriendsJson.geoJson(listOf(fresh, old, none), noon + 60_000))
        val features = geo.getJSONArray("features")
        assertEquals(1, features.length())
        val props = features.getJSONObject(0).getJSONObject("properties")
        assertEquals("따옴표\"이름", props.getString("nickname"))
        assertEquals("a", props.getString("user_id"))
        assertEquals(127.4, features.getJSONObject(0).getJSONObject("geometry").getJSONArray("coordinates").getDouble(0), 0.0)
    }

    @Test fun agoTexts() {
        assertEquals("방금", FriendsText.ago(noon, noon + 30_000))
        assertEquals("방금", FriendsText.ago(noon, noon - 5_000)) // phone clock a little behind
        assertEquals("3분 전", FriendsText.ago(noon, noon + 3 * 60_000 + 10_000))
        assertEquals("2시간 전", FriendsText.ago(noon, noon + 125 * 60_000))
        assertEquals("1일 전", FriendsText.ago(noon, noon + 25 * 60 * 60_000L))
    }

    @Test fun freshnessIsTenMinutes() {
        assertTrue(FriendsText.isFresh(noon, noon + 10 * 60_000))
        assertFalse(FriendsText.isFresh(noon, noon + 10 * 60_000 + 1))
    }

    @Test fun friendStatusLine() {
        val sharing = Friend("a", "A", FriendLocation(0.0, 0.0, 0.0, noon), noon + 1)
        assertEquals("위치 공유 중 · 3분 전", FriendsText.friendStatus(sharing, noon + 3 * 60_000))
        assertEquals("위치 공유 안 함", FriendsText.friendStatus(sharing, noon + 11 * 60_000))
        assertEquals("위치 공유 안 함", FriendsText.friendStatus(Friend("b", "B", null, null), noon))
    }

    @Test fun nicknamesAndCodesAreCleanedLikeTheServer() {
        assertEquals("민 지", FriendsText.cleanNickname("  민   지 "))
        assertNull(FriendsText.cleanNickname("   "))
        assertNull(FriendsText.cleanNickname("가".repeat(21)))
        assertEquals("가".repeat(20), FriendsText.cleanNickname("가".repeat(20)))
        assertEquals("ABC234", FriendsText.cleanCode(" abc-234 "))
    }

    @Test fun shareSwitchSendsEveryThirtySecondsInTheForegroundWithNoEnd() {
        var share = ShareState()
        assertFalse(share.on)
        assertFalse(share.shouldSend(noon, foreground = true))
        share = share.start()
        assertTrue(share.on)
        assertTrue(share.shouldSend(noon, foreground = true))
        assertFalse(share.shouldSend(noon, foreground = false))
        share = share.sent(noon)
        assertFalse(share.shouldSend(noon + 29_000, foreground = true))
        assertTrue(share.shouldSend(noon + 30_000, foreground = true))
        // No expiry: still on hours later.
        val later = noon + 5 * 60 * 60_000L
        share = share.sent(later)
        assertTrue(share.on)
        assertTrue(share.shouldSend(later + 30_000, foreground = true))
        assertEquals(ShareState(), share.stop())
        assertFalse(share.stop().shouldSend(later + 60_000, foreground = true))
    }

    @Test fun switchRestoredOnAfterRestartSendsAtOnce() {
        // Only "on" is kept across restarts; the first tick in the foreground sends.
        val restored = ShareState(on = true)
        assertTrue(restored.shouldSend(noon, foreground = true))
        assertFalse(restored.shouldSend(noon, foreground = false))
    }

    @Test fun pollingOnlyWithAnIdInTheForegroundOnMapOrFriendsTab() {
        assertFalse(FriendPolling.shouldPoll(hasAccount = false, foreground = true, tab = MainTab.MAP))
        assertFalse(FriendPolling.shouldPoll(hasAccount = false, foreground = true, tab = MainTab.FRIENDS))
        assertFalse(FriendPolling.shouldPoll(hasAccount = true, foreground = false, tab = MainTab.MAP))
        assertFalse(FriendPolling.shouldPoll(hasAccount = true, foreground = true, tab = MainTab.TIMETABLE))
        assertFalse(FriendPolling.shouldPoll(hasAccount = true, foreground = true, tab = MainTab.SENSORS))
        assertTrue(FriendPolling.shouldPoll(hasAccount = true, foreground = true, tab = MainTab.MAP))
        assertTrue(FriendPolling.shouldPoll(hasAccount = true, foreground = true, tab = MainTab.FRIENDS))
    }

    @Test fun theMapLayerWaitsForASharingFriend() {
        val sharing = Friend("a", "A", FriendLocation(0.0, 0.0, 0.0, noon), noon + 1)
        val quiet = Friend("b", "B", null, null)
        assertFalse(FriendPolling.needsLayer(false, listOf(sharing), noon))
        assertFalse(FriendPolling.needsLayer(true, emptyList(), noon))
        assertFalse(FriendPolling.needsLayer(true, listOf(quiet), noon))
        assertFalse(FriendPolling.needsLayer(true, listOf(sharing), noon + 11 * 60_000))
        assertTrue(FriendPolling.needsLayer(true, listOf(quiet, sharing), noon))
    }

    @Test fun consentComesOnceThenPermissionThenStart() {
        assertEquals(ShareStep.ASK_CONSENT, ShareFlow.next(consented = false, hasPermission = true))
        assertEquals(ShareStep.ASK_CONSENT, ShareFlow.next(consented = false, hasPermission = false))
        assertEquals(ShareStep.ASK_PERMISSION, ShareFlow.next(consented = true, hasPermission = false))
        assertEquals(ShareStep.START, ShareFlow.next(consented = true, hasPermission = true))
    }
}
