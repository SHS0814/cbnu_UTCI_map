package kr.ac.cbnu.campusshade

import kotlin.math.hypot
import kotlin.math.pow

/**
 * How walking routes and their start/end pins look and are touched. Pure
 * Kotlin so the numbers and the hit test can be unit tested; RouteLayer and
 * PinDragger use them.
 */
object RouteStyle {
    // ---- 경로선: 보행로 폭 느낌으로 가늘게, 밑의 지도 길이 비치게 ----

    /** Exponential base of the zoom interpolation, as MapLibre's interpolate(exponential(base)). */
    const val WIDTH_BASE = 1.5f
    /** (zoom, width px) stops for the coloured line and its casing. */
    val LINE_WIDTH = listOf(15f to 2.5f, 18f to 4f)
    val CASING_WIDTH = listOf(15f to 4f, 18f to 6.5f)
    const val LINE_OPACITY = 0.9f
    /** Half-transparent white casing, so the base map shows through around the line. */
    const val CASING_COLOR = 0xB3FFFFFF.toInt()

    /** The width MapLibre draws at [zoom] for exponential [stops] (clamped outside them). */
    fun widthAt(stops: List<Pair<Float, Float>>, zoom: Float, base: Float = WIDTH_BASE): Float {
        if (zoom <= stops.first().first) return stops.first().second
        if (zoom >= stops.last().first) return stops.last().second
        val i = stops.indexOfLast { it.first <= zoom }
        val (z0, w0) = stops[i]
        val (z1, w1) = stops[i + 1]
        val t = if (base == 1f) (zoom - z0) / (z1 - z0)
        else ((base.toDouble().pow((zoom - z0).toDouble()) - 1) / (base.toDouble().pow((z1 - z0).toDouble()) - 1)).toFloat()
        return w0 + (w1 - w0) * t
    }

    // ---- 출발·도착 핀: 눈물을 뒤집은 모양, 끝(아래 가운데)이 좌표를 가리킨다 ----

    const val PIN_START_IMAGE = "route-pin-start"
    const val PIN_END_IMAGE = "route-pin-end"
    /** Drawable size (res/drawable/ic_route_pin_*.xml): 28 × 36 dp, tip at the bottom centre. */
    const val PIN_WIDTH_DP = 28f
    const val PIN_HEIGHT_DP = 36f
    /** The round head: its centre above the tip and its radius, in dp. */
    const val PIN_HEAD_ABOVE_TIP_DP = 23f
    const val PIN_HEAD_RADIUS_DP = 12f
    /** Extra reach around the head and the stem for a finger. */
    const val PIN_TOUCH_SLOP_DP = 12f
    /** While dragged the tip sits this far above the finger, so the finger never hides it. */
    const val PIN_DRAG_LIFT_DP = 56f

    /**
     * How far a touch at ([x], [y]) is from the pin whose tip is at
     * ([tipX], [tipY]) (screen px), measured to the head's centre; null when
     * the touch misses the pin: neither near the head nor on the stem down to
     * the tip, with [PIN_TOUCH_SLOP_DP] to spare.
     */
    fun pinTouchDistance(tipX: Float, tipY: Float, x: Float, y: Float, density: Float): Float? {
        val headY = tipY - PIN_HEAD_ABOVE_TIP_DP * density
        val toHead = hypot(x - tipX, y - headY)
        val slop = PIN_TOUCH_SLOP_DP * density
        val onHead = toHead <= (PIN_HEAD_RADIUS_DP * density + slop)
        val onStem = y in headY..(tipY + slop) && kotlin.math.abs(x - tipX) <= PIN_WIDTH_DP / 2 * density
        return if (onHead || onStem) toHead else null
    }

    /** Where the pin's tip goes while a finger at ([x], [y]) drags it: straight above. */
    fun dragTip(x: Float, y: Float, density: Float): Pair<Float, Float> = x to y - PIN_DRAG_LIFT_DP * density
}
