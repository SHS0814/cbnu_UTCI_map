package kr.ac.cbnu.campusshade

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class TurnSide { LEFT, RIGHT, BACK }

/** A bend of more than [Navigation.TURN_DEG] at [atM] metres along the route. */
data class Turn(val atM: Double, val side: TurnSide)

/** Where the walker is on the route and what comes next. */
data class NavState(
    val alongM: Double,
    val offRouteM: Double,
    val remainingM: Double,
    val remainingMinutes: Double,
    val nextTurn: Turn?,
    val toTurnM: Double?,
    val offRoute: Boolean,
    val arrived: Boolean,
)

/**
 * Simple walking guidance from the route geometry alone (no street names or
 * turn data): progress along the line, the next bend, off-route and arrival.
 * Pure Kotlin so it can be unit tested.
 */
object Navigation {
    const val OFF_ROUTE_M = 30.0
    const val ARRIVE_M = 20.0
    const val TURN_DEG = 30.0
    /** Bearings are taken this far before and after a vertex, so tiny zigzags don't count. */
    const val TURN_WINDOW_M = 8.0
    /** Bends closer than this are one turn (the sharpest). */
    const val TURN_MERGE_M = 10.0

    /** (metres along, metres off) of [p]'s nearest point on [line], preferring not to jump back from [previousAlong]. */
    fun project(line: List<LngLat>, p: LngLat, previousAlong: Double? = null, along: DoubleArray = RoutePlan.cumulative(line)): Pair<Double, Double> {
        val lat0 = p.lat * PI / 180
        val k = 6_371_000.0 * PI / 180
        fun x(q: LngLat) = (q.lon - p.lon) * k * cos(lat0)
        fun y(q: LngLat) = (q.lat - p.lat) * k
        var best = 0.0 to Double.MAX_VALUE
        var bestScore = Double.MAX_VALUE
        for (i in 0 until line.size - 1) {
            val ax = x(line[i]); val ay = y(line[i]); val bx = x(line[i + 1]); val by = y(line[i + 1])
            val dx = bx - ax; val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val d = hypot(ax + t * dx, ay + t * dy)
            val m = along[i] + t * (along[i + 1] - along[i])
            val score = d + if (previousAlong != null && m < previousAlong - 15) 20.0 else 0.0
            if (score < bestScore) { bestScore = score; best = m to d }
        }
        return best
    }

    fun bearing(a: LngLat, b: LngLat): Double {
        val dx = (b.lon - a.lon) * cos(a.lat * PI / 180)
        val dy = b.lat - a.lat
        return (atan2(dx, dy) * 180 / PI + 360) % 360
    }

    fun turns(line: List<LngLat>): List<Turn> {
        val along = RoutePlan.cumulative(line)
        val total = along.last()
        val raw = (1 until line.size - 1).mapNotNull { i ->
            val c = along[i]
            if (c < 1 || total - c < 1) return@mapNotNull null
            val before = RoutePlan.pointAt(line, (c - TURN_WINDOW_M).coerceAtLeast(0.0), along)
            val after = RoutePlan.pointAt(line, (c + TURN_WINDOW_M).coerceAtMost(total), along)
            var angle = bearing(line[i], after) - bearing(before, line[i])
            angle = ((angle + 540) % 360) - 180
            if (abs(angle) > TURN_DEG) c to angle else null
        }
        val merged = mutableListOf<Pair<Double, Double>>()
        for (t in raw) {
            val last = merged.lastOrNull()
            if (last != null && t.first - last.first < TURN_MERGE_M) {
                if (abs(t.second) > abs(last.second)) merged[merged.size - 1] = t
            } else merged += t
        }
        return merged.map { (m, a) -> Turn(m, if (abs(a) > 150) TurnSide.BACK else if (a > 0) TurnSide.RIGHT else TurnSide.LEFT) }
    }

    fun state(line: List<LngLat>, turns: List<Turn>, walkMinutes: Double, p: LngLat, previousAlong: Double? = null): NavState {
        val along = RoutePlan.cumulative(line)
        val total = along.last()
        val (m, off) = project(line, p, previousAlong, along)
        val remaining = (total - m).coerceAtLeast(0.0)
        val next = turns.firstOrNull { it.atM > m + 1 }
        val arrived = RoutePlan.metres(p, line.last()) <= ARRIVE_M
        return NavState(
            alongM = m,
            offRouteM = off,
            remainingM = remaining,
            remainingMinutes = if (total > 0) walkMinutes * remaining / total else 0.0,
            nextTurn = next,
            toTurnM = next?.let { it.atM - m },
            offRoute = !arrived && off > OFF_ROUTE_M,
            arrived = arrived,
        )
    }

    /** "20 m" rounded to 5 m (at least 5). */
    fun aheadText(m: Double): String = "${((m / 5).roundToInt() * 5).coerceAtLeast(5)} m"

    /** "320 m · 4분 남음" (minutes rounded up, so the last stretch still says 1분). */
    fun remainingText(s: NavState): String {
        val minutes = kotlin.math.ceil(s.remainingMinutes - 1e-9).toInt().coerceAtLeast(if (s.remainingM > 0) 1 else 0)
        return "${RoutePlan.distance(s.remainingM)} · ${minutes}분 남음"
    }

    fun instruction(s: NavState): String = when {
        s.arrived -> "도착했어요"
        s.offRoute -> "경로를 벗어났어요"
        s.nextTurn == null -> "도착지까지 직진"
        else -> "${aheadText(s.toTurnM!!)} 앞 " + when (s.nextTurn.side) {
            TurnSide.LEFT -> "왼쪽"
            TurnSide.RIGHT -> "오른쪽"
            TurnSide.BACK -> "유턴"
        }
    }
}
