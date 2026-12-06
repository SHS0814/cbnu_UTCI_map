package kr.ac.cbnu.campusshade

/** Where the route sheet rests: full card list, or folded to the selected route's summary. */
enum class SheetSpot { EXPANDED, COLLAPSED }

/**
 * Where the route sheet goes. Routes arrive in the expanded list (at most
 * [MAX_SCREEN_SHARE] of the screen, cards scroll inside) so they can be
 * compared; picking a route (card or line) folds it so the map shows the
 * routes, the summary of the pick staying in view. Pure for unit tests.
 */
object RouteSheetState {
    /** The expanded sheet never takes more than this share of the screen height. */
    const val MAX_SCREEN_SHARE = 0.55f

    fun maxHeight(screenHeightPx: Int): Int = (screenHeightPx * MAX_SCREEN_SHARE).toInt()

    /**
     * New routes: expanded to compare them, except a refresh of the same start
     * and end (another time of day) while the user has folded it.
     */
    fun afterRoutes(sameEnds: Boolean, current: SheetSpot): SheetSpot =
        if (sameEnds && current == SheetSpot.COLLAPSED) SheetSpot.COLLAPSED else SheetSpot.EXPANDED

    /** A route picked by its card or its line: fold so the map shows it. */
    fun afterSelect(): SheetSpot = SheetSpot.COLLAPSED

    /** A tap on the folded summary opens the list again. */
    fun afterPeekTap(): SheetSpot = SheetSpot.EXPANDED
}

/** Camera padding (px) around the routes so they fit the map left visible between the top bar and the sheet. */
data class CameraPadding(val left: Int, val top: Int, val right: Int, val bottom: Int)

object RouteCamera {
    /**
     * Padding for fitting a route into a [screenHeight] px map whose top is
     * covered down to [topBarBottom] (search bar) and whose bottom by
     * [sheetHeight] px of route sheet, with [margin] px around. If too little
     * map would be left (under [minSpan] px), the sheet side gives way first,
     * then the top, so the fit still has room. The camera is fitted flat (tilt
     * 0), so this is exact on screen.
     */
    fun padding(screenHeight: Int, topBarBottom: Int, sheetHeight: Int, margin: Int, minSpan: Int): CameraPadding {
        var top = topBarBottom.coerceAtLeast(0) + margin
        var bottom = sheetHeight.coerceAtLeast(0) + margin
        val room = screenHeight - minSpan
        if (top + bottom > room) bottom = (room - top).coerceAtLeast(margin)
        if (top + bottom > room) top = (room - bottom).coerceAtLeast(margin)
        return CameraPadding(margin, top, margin, bottom)
    }
}

/** The end of a route a tap on the map sets in "pick on map" mode. */
enum class RouteRole { START, END }

/**
 * "Pick on map" from the route sheet's title: tapping 출발지 or 도착지 makes the
 * next single map tap set that end. Pure Kotlin so it can be unit tested.
 */
object RoutePick {
    /** Tapping [tapped]'s name while [current] is being picked: the same name again cancels. */
    fun afterLabelTap(current: RouteRole?, tapped: RouteRole): RouteRole? = if (current == tapped) null else tapped

    /**
     * Max widths (px) for the start and end names, [start] and [end] px wide on
     * one line, sharing [available] px. Both fit: no limit. Otherwise a short
     * name keeps its width and the other gets the rest, or they split evenly
     * (and wrap or ellipsize inside their half).
     */
    fun titleWidths(available: Int, start: Int, end: Int): Pair<Int, Int> {
        if (start + end <= available) return Int.MAX_VALUE to Int.MAX_VALUE
        val half = (available / 2).coerceAtLeast(0)
        return when {
            start <= half -> Int.MAX_VALUE to (available - start).coerceAtLeast(0)
            end <= half -> (available - end).coerceAtLeast(0) to Int.MAX_VALUE
            else -> half to (available - half).coerceAtLeast(0)
        }
    }
}
