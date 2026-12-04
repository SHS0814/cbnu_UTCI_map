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
