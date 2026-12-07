package kr.ac.cbnu.campusshade

import java.util.Locale
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point as GeoJSON gives it. */
data class LngLat(val lon: Double, val lat: Double)

/** One stretch of a route in walking order (/api/route "exposure"): [startM]..[endM] from the start. */
data class Exposure(val startM: Double, val endM: Double, val sun: Boolean?, val stress: String) {
    companion object {
        const val NONE = "none"
        const val HEAT = "heat"
        const val COLD = "cold"
    }
}

/** One route of an /api/route response, as the route sheet and the map need it. */
data class RouteOption(
    val kind: String,
    val mode: String,
    val lengthM: Double,
    val extraM: Double,
    val walkMinutes: Double,
    val sunMinutes: Double,
    val sunShare: Double,
    val coldMinutes: Double,
    val strongHeatMinutes: Double,
    val coordinates: List<LngLat>,
    /** Null when the server does not send it yet. */
    val exposure: List<Exposure>? = null,
    /** Length-weighted mean felt temperature (UTCI, °C); NaN when the server leaves it out. */
    val meanUtci: Double = Double.NaN,
)

/** What a stretch of the route bar shows. */
enum class BarPart { SUN, SHADE, UNKNOWN, COLD, HEAT }

/** The right-hand figure of a route card: sun (or, when it is hot, shade) minutes and the change from the shortest. */
data class RouteMetric(val shade: Boolean, val minutes: Double, val diffMinutes: Double?)

/**
 * The route sheet's and the route lines' pure logic: which route to pick
 * first, the numbers on each card, the time bar, and the sunny pieces of a
 * line. Everything works without the newer "exposure"/"recommended" fields.
 */
object RoutePlan {
    const val SHORTEST = "shortest"
    const val BALANCED = "balanced"
    const val COOLEST = "coolest"
    /** Without "recommended", the first of these the response has. */
    val RECOMMENDED_ORDER = listOf(BALANCED, COOLEST, SHORTEST)
    private const val EARTH_RADIUS_M = 6_371_000.0

    /** The response's "recommended" when it names one of [kinds], else by [RECOMMENDED_ORDER]. */
    fun recommended(fromServer: String?, kinds: List<String>): String? =
        fromServer?.takeIf { it in kinds }
            ?: RECOMMENDED_ORDER.firstOrNull { it in kinds }
            ?: kinds.firstOrNull()

    /** "균형 경로", "최단 경로", "그늘길"/"햇볕길". */
    fun name(kind: String, mode: String): String = when (kind) {
        SHORTEST -> "최단 경로"
        BALANCED -> "균형 경로"
        COOLEST -> if (mode == RouteSummary.MODE_COLD) "햇볕길" else "그늘길"
        else -> kind
    }

    /** "11" (minutes, rounded, at least 1). */
    fun minutes(route: RouteOption): String = route.walkMinutes.roundToIntAtLeast1().toString()

    /** "788 m", or "1.2 km" from 1000 m. */
    fun distance(metres: Double): String =
        if (metres < 1000) "${Math.round(metres)} m" else "%.1f km".format(Locale.ROOT, metres / 1000)

    /**
     * Sun minutes on each card; when it is hot ([mode] heat) shade minutes, since
     * shade is what the 그늘길 buys. The difference is against the shortest route
     * and left out for the shortest itself.
     */
    fun metric(route: RouteOption, shortest: RouteOption?): RouteMetric {
        val shade = route.mode == RouteSummary.MODE_HEAT
        fun value(r: RouteOption) = if (shade) (r.walkMinutes - r.sunMinutes).coerceAtLeast(0.0) else r.sunMinutes
        val diff = if (shortest == null || route.kind == SHORTEST) null else value(route) - value(shortest)
        return RouteMetric(shade, value(route), diff)
    }

    /** "8.8분". */
    fun metricMinutes(minutes: Double): String = "%.1f분".format(Locale.ROOT, minutes)

    /** "+0.7분" / "−0.3분"; null when there is nothing worth showing. */
    fun diffText(diff: Double?): String? {
        if (diff == null || abs(diff) < 0.05) return null
        return "%+.1f분".format(Locale.ROOT, diff).replace("-", "−")
    }

    /** "40.4°". */
    fun feltText(utci: Double): String = "%.1f°".format(Locale.ROOT, utci)

    /** Mean felt temperature minus the shortest route's; null for the shortest itself or when either is missing. */
    fun feltDiff(route: RouteOption, shortest: RouteOption?): Double? {
        if (shortest == null || route.kind == SHORTEST) return null
        if (route.meanUtci.isNaN() || shortest.meanUtci.isNaN()) return null
        return route.meanUtci - shortest.meanUtci
    }

    /** "−2.7°" / "+5.3°"; null when there is nothing worth showing. */
    fun feltDiffText(diff: Double?): String? {
        if (diff == null || abs(diff) < 0.05) return null
        return "%+.1f°".format(Locale.ROOT, diff).replace("-", "−")
    }

    /**
     * The map bubble over the chosen route: "체감 −2.7°", or without the felt
     * temperature "햇빛 +0.7분"; null without a difference.
     */
    fun bubbleText(route: RouteOption, shortest: RouteOption?): String? {
        if (!route.meanUtci.isNaN()) return feltDiffText(feltDiff(route, shortest))?.let { "체감 $it" }
        val metric = metric(route, shortest)
        val diff = diffText(metric.diffMinutes) ?: return null
        return (if (metric.shade) "그늘 " else "햇빛 ") + diff
    }

    /**
     * The time bar in walking order as (part, share of the walk) with equal
     * neighbours merged. Walking speed is constant, so a stretch's share of the
     * time is its share of the length. Heat or cold stress outranks sun/shade.
     * Without exposure: the sunny share, then the rest as shade.
     */
    fun bar(route: RouteOption): List<Pair<BarPart, Double>> {
        val exposure = route.exposure?.filter { it.endM > it.startM }
        val parts = if (exposure.isNullOrEmpty()) {
            val sun = when {
                route.walkMinutes > 0 -> route.sunMinutes / route.walkMinutes
                else -> route.sunShare
            }.coerceIn(0.0, 1.0)
            listOf(BarPart.SUN to sun, BarPart.SHADE to 1 - sun)
        } else {
            val total = exposure.sumOf { it.endM - it.startM }
            exposure.map { part(it) to (it.endM - it.startM) / total }
        }
        val merged = mutableListOf<Pair<BarPart, Double>>()
        for ((p, share) in parts) {
            if (share <= 0) continue
            val last = merged.lastOrNull()
            if (last != null && last.first == p) merged[merged.size - 1] = p to last.second + share
            else merged += p to share
        }
        return merged
    }

    fun part(exposure: Exposure): BarPart = when (exposure.stress) {
        Exposure.HEAT -> BarPart.HEAT
        Exposure.COLD -> BarPart.COLD
        else -> when (exposure.sun) {
            true -> BarPart.SUN
            false -> BarPart.SHADE
            null -> BarPart.UNKNOWN
        }
    }

    /**
     * The third legend item for [mode]: cold → 추운 구간, heat → 더운 구간,
     * none → nothing. [present] is whether [route] has such stretches: from
     * exposure when given, else from the cold/strong-heat minutes.
     */
    fun stressLegend(mode: String, route: RouteOption?): Pair<String, Boolean>? {
        val (label, part, minutes) = when (mode) {
            RouteSummary.MODE_COLD -> Triple("추운 구간", BarPart.COLD, route?.coldMinutes ?: 0.0)
            RouteSummary.MODE_HEAT -> Triple("더운 구간", BarPart.HEAT, route?.strongHeatMinutes ?: 0.0)
            else -> return null
        }
        val present = if (route?.exposure != null) bar(route).any { it.first == part } else minutes > 0.05
        return (if (present) label else "$label 없음") to present
    }

    /** Metres between two points (haversine). */
    fun metres(a: LngLat, b: LngLat): Double {
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Distance from the start to each vertex. */
    fun cumulative(line: List<LngLat>): DoubleArray {
        val out = DoubleArray(line.size)
        for (i in 1 until line.size) out[i] = out[i - 1] + metres(line[i - 1], line[i])
        return out
    }

    /** The point [m] metres along [line] (clamped to its ends). */
    fun pointAt(line: List<LngLat>, m: Double, along: DoubleArray = cumulative(line)): LngLat {
        if (line.isEmpty()) throw IllegalArgumentException("empty line")
        if (m <= 0 || line.size == 1) return line.first()
        if (m >= along.last()) return line.last()
        val i = along.indexOfFirst { it >= m }.coerceAtLeast(1)
        val seg = along[i] - along[i - 1]
        val t = if (seg <= 0) 0.0 else (m - along[i - 1]) / seg
        val a = line[i - 1]
        val b = line[i]
        return LngLat(a.lon + (b.lon - a.lon) * t, a.lat + (b.lat - a.lat) * t)
    }

    /** The part of [line] from [fromM] to [toM] metres along it, cut at both ends. */
    fun slice(line: List<LngLat>, fromM: Double, toM: Double, along: DoubleArray = cumulative(line)): List<LngLat> {
        if (line.size < 2 || toM <= fromM) return emptyList()
        val out = mutableListOf(pointAt(line, fromM, along))
        for (i in line.indices) if (along[i] > fromM && along[i] < toM) out += line[i]
        out += pointAt(line, toM, along)
        return out
    }

    /**
     * The pieces of [route]'s line whose exposure matches [keep] (e.g. sunny
     * ones), each cut at its stretch's ends. The exposure metres are scaled to
     * the line's own measured length, so a slightly different length_m never
     * shifts the pieces off the line. Empty without exposure.
     */
    fun pieces(route: RouteOption, keep: (Exposure) -> Boolean): List<List<LngLat>> {
        val exposure = route.exposure ?: return emptyList()
        if (route.coordinates.size < 2 || exposure.isEmpty()) return emptyList()
        val along = cumulative(route.coordinates)
        val declared = exposure.maxOf { it.endM }.takeIf { it > 0 } ?: return emptyList()
        val scale = along.last() / declared
        // 이웃한 같은 종류 구간은 한 조각으로 잇는다.
        val out = mutableListOf<List<LngLat>>()
        var from: Double? = null
        var to = 0.0
        for (e in exposure.sortedBy { it.startM }) {
            if (keep(e)) {
                if (from == null || e.startM * scale > to + 0.01) {
                    from?.let { f -> out += slice(route.coordinates, f, to, along) }
                    from = e.startM * scale
                }
                to = e.endM * scale
            } else {
                from?.let { f -> out += slice(route.coordinates, f, to, along) }
                from = null
            }
        }
        from?.let { f -> out += slice(route.coordinates, f, to, along) }
        return out.filter { it.size >= 2 }
    }

    /** The point halfway along [route], for the map bubble. */
    fun midpoint(route: RouteOption): LngLat? =
        route.coordinates.takeIf { it.isNotEmpty() }?.let { line ->
            val along = cumulative(line)
            pointAt(line, along.last() / 2, along)
        }

    private fun Double.roundToIntAtLeast1(): Int = Math.round(this).toInt().coerceAtLeast(1)
}
