package kr.ac.cbnu.campusshade

import org.json.JSONArray
import org.json.JSONObject

/** An /api/route response as the app uses it. */
data class RouteResult(
    val mode: String,
    val routes: List<RouteOption>,
    /** The route chosen first: the response's "recommended", else RoutePlan's order. */
    val recommended: String?,
    val solarAltitude: Double,
) {
    val shortest: RouteOption? get() = routes.firstOrNull { it.kind == RoutePlan.SHORTEST } ?: routes.firstOrNull()
    fun route(kind: String?): RouteOption? = routes.firstOrNull { it.kind == kind }
}

/** Reads /api/route defensively: unknown or missing fields fall back, never throw for "exposure". */
object RouteParse {
    fun parse(root: JSONObject): RouteResult {
        val features = root.optJSONObject("routes")?.optJSONArray("features") ?: JSONArray()
        val altitude = root.optJSONObject("solar")?.optDouble("altitude", 0.0) ?: 0.0
        val routes = (0 until features.length()).mapNotNull { i -> route(features.optJSONObject(i)) }
        val mode = root.optString("mode").ifEmpty { routes.firstOrNull()?.mode ?: RouteSummary.MODE_NONE }
        val recommended = root.optString("recommended").takeIf { it.isNotEmpty() && it != "null" }
        return RouteResult(mode, routes, RoutePlan.recommended(recommended, routes.map { it.kind }), altitude)
    }

    private fun route(feature: JSONObject?): RouteOption? {
        val p = feature?.optJSONObject("properties") ?: return null
        val geometry = feature.optJSONObject("geometry")
        val coords = geometry?.takeIf { it.optString("type") == "LineString" }?.optJSONArray("coordinates") ?: return null
        val line = (0 until coords.length()).mapNotNull { i ->
            coords.optJSONArray(i)?.takeIf { it.length() >= 2 }?.let { LngLat(it.getDouble(0), it.getDouble(1)) }
        }
        if (line.size < 2) return null
        val walk = p.optDouble("walk_minutes", Double.NaN)
        return RouteOption(
            kind = p.optString("kind").ifEmpty { return null },
            mode = p.optString("mode").ifEmpty { RouteSummary.MODE_NONE },
            lengthM = p.optDouble("length_m", 0.0),
            extraM = p.optDouble("extra_m", 0.0),
            walkMinutes = if (walk.isNaN()) p.optDouble("length_m", 0.0) / 72.0 else walk,
            sunMinutes = p.optDouble("sun_minutes", 0.0),
            sunShare = p.optDouble("sun_share", 0.0),
            coldMinutes = p.optDouble("cold_minutes", 0.0),
            strongHeatMinutes = p.optDouble("strong_heat_minutes", 0.0),
            coordinates = line,
            exposure = exposure(p.optJSONArray("exposure")),
            meanUtci = p.optDouble("mean_utci", Double.NaN),
        )
    }

    private fun exposure(array: JSONArray?): List<Exposure>? {
        array ?: return null
        val parts = (0 until array.length()).mapNotNull { i ->
            val e = array.optJSONObject(i) ?: return@mapNotNull null
            val start = e.optDouble("start_m", Double.NaN)
            val end = e.optDouble("end_m", Double.NaN)
            if (start.isNaN() || end.isNaN() || end <= start) return@mapNotNull null
            val sun = when (val v = e.opt("sun")) { is Boolean -> v; else -> null }
            val stress = e.optString("stress").takeIf { it == Exposure.HEAT || it == Exposure.COLD } ?: Exposure.NONE
            Exposure(start, end, sun, stress)
        }
        return parts.takeIf { it.isNotEmpty() }
    }
}
