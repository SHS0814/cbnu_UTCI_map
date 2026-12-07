package kr.ac.cbnu.campusshade

import kr.ac.cbnu.campusshade.MapTapAction.CLOSE_SEARCH_RESULTS
import kr.ac.cbnu.campusshade.MapTapAction.CLOSE_SELECTION
import kr.ac.cbnu.campusshade.MapTapAction.HIDE_UI
import kr.ac.cbnu.campusshade.MapTapAction.ROUTE_TO_FRIEND
import kr.ac.cbnu.campusshade.MapTapAction.OPEN_SENSOR
import kr.ac.cbnu.campusshade.MapTapAction.PICK_ROUTE_END
import kr.ac.cbnu.campusshade.MapTapAction.SELECT_BUILDING
import kr.ac.cbnu.campusshade.MapTapAction.SELECT_BUILDING_AND_SHOW_UI
import kr.ac.cbnu.campusshade.MapTapAction.SELECT_ROUTE
import kr.ac.cbnu.campusshade.MapTapAction.SHOW_UI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImmersiveTest {
    private fun tap(hidden: Boolean = false, results: Boolean = false, selection: Boolean = false, target: TapTarget) =
        Immersive.onMapTap(hidden, results, selection, target)

    @Test fun onlyEmptyMapWithNothingOpenHides() {
        assertEquals(HIDE_UI, tap(target = TapTarget.EMPTY))
        assertEquals(OPEN_SENSOR, tap(target = TapTarget.SENSOR))
        assertEquals(SELECT_BUILDING, tap(target = TapTarget.BUILDING))
    }

    @Test fun anOpenPanelClosesFirst() {
        TapTarget.values().forEach { assertEquals(CLOSE_SEARCH_RESULTS, tap(results = true, target = it)) }
        assertEquals(CLOSE_SEARCH_RESULTS, tap(results = true, selection = true, target = TapTarget.EMPTY))
        assertEquals(CLOSE_SELECTION, tap(selection = true, target = TapTarget.EMPTY))
        // A map element still does its own thing with a building selected.
        assertEquals(SELECT_BUILDING, tap(selection = true, target = TapTarget.BUILDING))
        assertEquals(OPEN_SENSOR, tap(selection = true, target = TapTarget.SENSOR))
    }

    @Test fun whileHiddenEmptyMapBringsTheUiBack() {
        assertEquals(SHOW_UI, tap(hidden = true, target = TapTarget.EMPTY))
        // Panels hidden with the UI don't count.
        assertEquals(SHOW_UI, tap(hidden = true, results = true, selection = true, target = TapTarget.EMPTY))
        assertEquals(OPEN_SENSOR, tap(hidden = true, target = TapTarget.SENSOR))
        assertEquals(SELECT_BUILDING_AND_SHOW_UI, tap(hidden = true, target = TapTarget.BUILDING))
    }

    @Test fun hideThenShowRoundTrips() {
        var hidden = false
        repeat(4) {
            val action = tap(hidden = hidden, target = TapTarget.EMPTY)
            assertEquals(if (hidden) SHOW_UI else HIDE_UI, action)
            hidden = action == HIDE_UI
        }
        assertFalse(hidden)
    }

    @Test fun aRouteLineSelectsThatRouteAndNeverToggles() {
        assertEquals(SELECT_ROUTE, tap(target = TapTarget.ROUTE))
        assertEquals(SELECT_ROUTE, tap(hidden = true, target = TapTarget.ROUTE))
        assertEquals(SELECT_ROUTE, tap(selection = true, target = TapTarget.ROUTE))
    }

    @Test fun aFriendSquareRoutesToThatFriend() {
        assertEquals(ROUTE_TO_FRIEND, tap(target = TapTarget.FRIEND))
        assertEquals(ROUTE_TO_FRIEND, tap(hidden = true, target = TapTarget.FRIEND))
        assertEquals(ROUTE_TO_FRIEND, tap(selection = true, target = TapTarget.FRIEND))
        assertEquals(CLOSE_SEARCH_RESULTS, tap(results = true, target = TapTarget.FRIEND))
        // Not while navigating: the route being walked stays.
        assertNull(Immersive.onMapTap(false, false, false, TapTarget.FRIEND, navigating = true))
        assertEquals(MapTapAction.PICK_FRIEND, Immersive.onMapTap(false, false, false, TapTarget.FRIEND, picking = true))
    }

    @Test fun navigatingNeverToggles() {
        fun nav(target: TapTarget, hidden: Boolean = false) = Immersive.onMapTap(hidden, false, false, target, navigating = true)
        assertNull(nav(TapTarget.EMPTY))
        assertNull(nav(TapTarget.EMPTY, hidden = true))
        assertNull(nav(TapTarget.ROUTE))
        assertNull(nav(TapTarget.BUILDING))
        assertEquals(OPEN_SENSOR, nav(TapTarget.SENSOR))
    }

    @Test fun pickingAnEndTakesAnyTapFirst() {
        fun pick(target: TapTarget, hidden: Boolean = false, results: Boolean = false, selection: Boolean = false) =
            Immersive.onMapTap(hidden, results, selection, target, picking = true)
        TapTarget.values().forEach { target ->
            // A friend's square sets the picked end to that friend; anything else to the tapped spot.
            val expected = if (target == TapTarget.FRIEND) MapTapAction.PICK_FRIEND else PICK_ROUTE_END
            assertEquals(expected, pick(target))
            // A sensor dot does not open its sheet, and open panels or the hidden UI don't get in the way.
            assertEquals(expected, pick(target, results = true, selection = true))
            assertEquals(expected, pick(target, hidden = true))
        }
        // Never while navigating.
        assertNull(Immersive.onMapTap(false, false, false, TapTarget.EMPTY, navigating = true, picking = true))
        assertEquals(OPEN_SENSOR, Immersive.onMapTap(false, false, false, TapTarget.SENSOR, navigating = true, picking = true))
    }

    @Test fun backOnlyActsWhileHidden() {
        assertTrue(Immersive.handlesBack(uiHidden = true))
        assertFalse(Immersive.handlesBack(uiHidden = false))
    }

    @Test fun eachEdgeMovesTheViewJustOffScreen() {
        // A 100 × 50 view at (40, 60) on a 1080 × 2400 screen, 10 px to spare.
        fun offset(edge: Edge) = Immersive.offscreenOffset(edge, 40, 60, 140, 110, 1080, 2400, 10)
        assertEquals(0f to -120f, offset(Edge.TOP))
        assertEquals(0f to 2350f, offset(Edge.BOTTOM))
        assertEquals(-150f to 0f, offset(Edge.LEFT))
        assertEquals(1050f to 0f, offset(Edge.RIGHT))
        // After the move the view is wholly past the edge.
        assertTrue(110 + offset(Edge.TOP).second < 0)
        assertTrue(60 + offset(Edge.BOTTOM).second > 2400)
        assertTrue(140 + offset(Edge.LEFT).first < 0)
        assertTrue(40 + offset(Edge.RIGHT).first > 1080)
    }
}
