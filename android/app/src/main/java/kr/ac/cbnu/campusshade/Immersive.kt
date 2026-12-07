package kr.ac.cbnu.campusshade

/**
 * What a single tap on the map landed on. ROUTE is a route line (selects that
 * route); FRIEND a friend's dot (only drawn after opting in to friend sharing).
 */
enum class TapTarget { FRIEND, SENSOR, ROUTE, BUILDING, EMPTY }

/** What a single tap on the map does. */
enum class MapTapAction {
    CLOSE_SEARCH_RESULTS,
    CLOSE_SELECTION,
    OPEN_SENSOR,
    /** A friend's square: route from 내 위치 to them (the end follows them). */
    ROUTE_TO_FRIEND,
    SELECT_ROUTE,
    SELECT_BUILDING,
    /** The selection card lives in the hidden UI, so selecting brings the UI back. */
    SELECT_BUILDING_AND_SHOW_UI,
    HIDE_UI,
    SHOW_UI,
    /** "Pick on map" from the route sheet: the tap (building or point) sets that end. */
    PICK_ROUTE_END,
    /** "Pick on map" landing on a friend's square: that end follows the friend. */
    PICK_FRIEND,
}

/** The screen edge a floating control slides out through in immersive mode. */
enum class Edge { TOP, BOTTOM, LEFT, RIGHT }

/**
 * Immersive mode: a tap on empty map hides everything floating over the map,
 * another brings it back. Pure Kotlin so it can be unit tested. Drags,
 * pinches and double-tap zoom never reach here (MapLibre reports only
 * confirmed single taps), and a touch on a route pin is taken by PinDragger.
 */
object Immersive {
    /**
     * A single tap on the map. While the UI shows, an open panel closes first
     * and a tap on a map element keeps its own action; only a tap on empty map
     * with nothing open hides the UI. While hidden, nothing is open on screen,
     * so empty map brings the UI back and elements keep their actions. A tap on
     * a route line selects that route. While navigating only a sensor tap does
     * anything (null: nothing to do), so immersive mode never toggles.
     * While [picking] an end from the route sheet's title, any tap sets it
     * (a sensor dot or a route line too), before anything else closes.
     * A friend's square routes to that friend (or, while picking, sets the
     * picked end to them); while navigating it does nothing.
     */
    fun onMapTap(
        uiHidden: Boolean,
        searchResultsOpen: Boolean,
        selectionOpen: Boolean,
        target: TapTarget,
        navigating: Boolean = false,
        picking: Boolean = false,
    ): MapTapAction? {
        // 안내 중에는 몰입 모드를 켜고 끄지 않는다 (요소 탭은 그대로).
        if (navigating) {
            return when (target) {
                TapTarget.SENSOR -> MapTapAction.OPEN_SENSOR
                else -> null
            }
        }
        if (picking) return if (target == TapTarget.FRIEND) MapTapAction.PICK_FRIEND else MapTapAction.PICK_ROUTE_END
        if (uiHidden) {
            return when (target) {
                TapTarget.FRIEND -> MapTapAction.ROUTE_TO_FRIEND
                TapTarget.SENSOR -> MapTapAction.OPEN_SENSOR
                TapTarget.ROUTE -> MapTapAction.SELECT_ROUTE
                TapTarget.BUILDING -> MapTapAction.SELECT_BUILDING_AND_SHOW_UI
                TapTarget.EMPTY -> MapTapAction.SHOW_UI
            }
        }
        if (searchResultsOpen) return MapTapAction.CLOSE_SEARCH_RESULTS
        return when (target) {
            TapTarget.FRIEND -> MapTapAction.ROUTE_TO_FRIEND
            TapTarget.SENSOR -> MapTapAction.OPEN_SENSOR
            TapTarget.ROUTE -> MapTapAction.SELECT_ROUTE
            TapTarget.BUILDING -> MapTapAction.SELECT_BUILDING
            TapTarget.EMPTY -> if (selectionOpen) MapTapAction.CLOSE_SELECTION else MapTapAction.HIDE_UI
        }
    }

    /** Back while the UI is hidden only brings it back. */
    fun handlesBack(uiHidden: Boolean): Boolean = uiHidden

    /**
     * How far a view at [left], [top], [right], [bottom] (screen pixels) must
     * move, as (dx, dy), to leave a [screenWidth] × [screenHeight] screen through
     * [edge] with [margin] to spare.
     */
    fun offscreenOffset(
        edge: Edge,
        left: Int, top: Int, right: Int, bottom: Int,
        screenWidth: Int, screenHeight: Int, margin: Int,
    ): Pair<Float, Float> = when (edge) {
        Edge.TOP -> 0f to -(bottom + margin).toFloat()
        Edge.BOTTOM -> 0f to (screenHeight - top + margin).toFloat()
        Edge.LEFT -> -(right + margin).toFloat() to 0f
        Edge.RIGHT -> (screenWidth - left + margin).toFloat() to 0f
    }
}
