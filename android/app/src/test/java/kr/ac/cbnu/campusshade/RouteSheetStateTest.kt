package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSheetStateTest {
    @Test fun selectingARouteFoldsTheSheet() {
        assertEquals(SheetSpot.COLLAPSED, RouteSheetState.afterSelect())
        assertEquals(SheetSpot.EXPANDED, RouteSheetState.afterPeekTap())
    }

    @Test fun newRoutesOpenTheListButARefreshKeepsItFolded() {
        assertEquals(SheetSpot.EXPANDED, RouteSheetState.afterRoutes(sameEnds = false, current = SheetSpot.COLLAPSED))
        assertEquals(SheetSpot.EXPANDED, RouteSheetState.afterRoutes(sameEnds = true, current = SheetSpot.EXPANDED))
        assertEquals(SheetSpot.COLLAPSED, RouteSheetState.afterRoutes(sameEnds = true, current = SheetSpot.COLLAPSED))
    }

    @Test fun expandedSheetLeavesMostOfTheMap() {
        // Galaxy S22: 2340 px tall
        assertEquals(1287, RouteSheetState.maxHeight(2340))
    }

    @Test fun paddingIsTopBarAndSheetPlusMargin() {
        val p = RouteCamera.padding(screenHeight = 2340, topBarBottom = 250, sheetHeight = 380, margin = 60, minSpan = 300)
        assertEquals(CameraPadding(60, 310, 60, 440), p)
    }

    @Test fun tallSheetGivesWaySoTheRouteStillHasRoom() {
        val p = RouteCamera.padding(screenHeight = 1000, topBarBottom = 200, sheetHeight = 900, margin = 40, minSpan = 300)
        assertEquals(240, p.top)
        assertEquals(460, p.bottom)
        assertTrue(1000 - p.top - p.bottom >= 300)
    }

    @Test fun hiddenTopBarCountsAsNone() {
        val p = RouteCamera.padding(screenHeight = 2000, topBarBottom = -150, sheetHeight = 300, margin = 50, minSpan = 300)
        assertEquals(50, p.top)
    }

    @Test fun tappingANameStartsPickingAndTheSameNameAgainCancels() {
        assertEquals(RouteRole.START, RoutePick.afterLabelTap(null, RouteRole.START))
        assertEquals(RouteRole.END, RoutePick.afterLabelTap(null, RouteRole.END))
        assertNull(RoutePick.afterLabelTap(RouteRole.START, RouteRole.START))
        assertNull(RoutePick.afterLabelTap(RouteRole.END, RouteRole.END))
        // The other name switches to picking that end.
        assertEquals(RouteRole.END, RoutePick.afterLabelTap(RouteRole.START, RouteRole.END))
        assertEquals(RouteRole.START, RoutePick.afterLabelTap(RouteRole.END, RouteRole.START))
    }

    @Test fun titleNamesThatFitAreNotLimited() {
        assertEquals(Int.MAX_VALUE to Int.MAX_VALUE, RoutePick.titleWidths(available = 600, start = 200, end = 300))
    }

    @Test fun aShortNameKeepsItsWidthAndTheLongOneGetsTheRest() {
        assertEquals(Int.MAX_VALUE to 500, RoutePick.titleWidths(available = 600, start = 100, end = 900))
        assertEquals(480 to Int.MAX_VALUE, RoutePick.titleWidths(available = 600, start = 900, end = 120))
    }

    @Test fun twoLongNamesSplitTheRow() {
        val (start, end) = RoutePick.titleWidths(available = 601, start = 800, end = 900)
        assertEquals(300, start)
        assertEquals(301, end)
    }
}
