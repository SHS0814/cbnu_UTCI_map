package kr.ac.cbnu.campusshade

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One entry of the course sensor server's GET /sensor/api/map, fetched by the
 * phone itself (our backend cannot reach that server). [tempC] is truncated to
 * a whole degree by the server; [time] is Korea local time.
 */
data class LiveSensor(
    val name: String,
    val latitude: Double?,
    val longitude: Double?,
    val tempC: Int?,
    val co2: Int?,
    val time: LocalDateTime?,
    val fresh: Boolean,
    val mode: String?,
)

/** Parsing, picking and merging the live sensor values. Pure Kotlin so it can be unit tested. */
object LiveSensors {
    private val NAME = Regex("^sensor\\s*0*(\\d{1,2})$", RegexOption.IGNORE_CASE)
    // "Wed Nov 11 11:23:23 2026" without the weekday (C's asctime; the day may be space-padded).
    private val TIME = DateTimeFormatter.ofPattern("MMM d HH:mm:ss yyyy", Locale.US)

    /** 'sensor 7', 'sensor07', 'Sensor 07' → 'sensor 07'; null for anything else (as backend sensor_api.normalize_name). */
    fun normalizeName(raw: String?): String? {
        val match = NAME.matchEntire(raw?.trim() ?: return null) ?: return null
        return "sensor %02d".format(Locale.ROOT, match.groupValues[1].toInt())
    }

    /** "Wed Nov 11 11:23:23 2026" → 2026-11-11T11:23:23; null when it does not read. */
    fun parseTime(raw: String?): LocalDateTime? {
        val parts = raw?.trim()?.split(Regex("\\s+")) ?: return null
        if (parts.size != 5) return null
        return runCatching { LocalDateTime.parse(parts.drop(1).joinToString(" "), TIME) }.getOrNull()
    }

    /**
     * The entries of a /sensor/api/map body with a 'sensor NN' name, names
     * normalised; null when the body is not a JSON array.
     */
    fun parse(body: String): List<LiveSensor>? {
        val array = try { JSONArray(body) } catch (_: JSONException) { return null }
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val name = normalizeName(item.string("sensor")) ?: return@mapNotNull null
            LiveSensor(
                name = name,
                latitude = item.number("latitude"),
                longitude = item.number("longitude"),
                tempC = item.number("temperature")?.toInt(),
                co2 = item.number("co2")?.toInt(),
                time = parseTime(item.string("time")),
                fresh = item.opt("fresh") as? Boolean ?: false,
                mode = item.string("mode"),
            )
        }
    }

    private fun JSONObject.string(key: String): String? = (opt(key) as? String)

    private fun JSONObject.number(key: String): Double? = (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }

    /**
     * One entry per name (the server lists some twice, e.g. direct and mobile):
     * a fresh one first, then the latest time, then a direct one.
     */
    fun best(live: List<LiveSensor>): Map<String, LiveSensor> =
        live.groupBy { it.name }.mapValues { (_, entries) ->
            entries.maxWith(
                compareBy<LiveSensor> { it.fresh }
                    .thenBy { it.time?.toEpochSecond(ZoneOffset.UTC) ?: Long.MIN_VALUE }
                    .thenBy { it.mode == "direct" }
            )
        }

    /**
     * Our /api/sensors list stays the base; live values attach by normalised
     * name. Sensors only in [live] that have a position are added after it.
     * Without [live] the base comes back unchanged.
     */
    fun merge(base: List<SensorSite>, live: List<LiveSensor>?): List<SensorSite> {
        if (live == null) return base
        val byName = best(live)
        val baseNames = mutableSetOf<String>()
        val merged = base.map { site ->
            val key = normalizeName(site.name) ?: normalizeName(site.id)
            key?.let { baseNames += it }
            site.copy(live = key?.let { byName[it] })
        }
        val extra = byName.values
            .filter { it.name !in baseNames && it.latitude != null && it.longitude != null }
            .sortedBy { it.name }
            .map { SensorSite(id = it.name, name = it.name, latitude = it.latitude!!, longitude = it.longitude!!, live = it) }
        return merged + extra
    }

    /** "방금", "3분 전", "2시간 전", or "11/11 11:23" past a day; null without a time. */
    fun ago(time: LocalDateTime?, now: LocalDateTime): String? {
        time ?: return null
        val minutes = Duration.between(time, now).toMinutes()
        return when {
            minutes < 1 -> "방금"
            minutes < 60 -> "${minutes}분 전"
            minutes < 24 * 60 -> "${minutes / 60}시간 전"
            else -> time.format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        }
    }

    /** "15° · CO₂ 400 · 3분 전": the live value as the sensor tab, sheet and map labels show it. */
    fun line(live: LiveSensor, now: LocalDateTime): String = listOfNotNull(
        live.tempC?.let { "$it°" } ?: "기온 —",
        live.co2?.let { "CO₂ $it" },
        ago(live.time, now),
    ).joinToString(" · ")

    /** The /api/sensors-style GeoJSON the map's sensor layer draws, with "label" and "stale" for the live value. */
    fun geoJson(sites: List<SensorSite>, now: LocalDateTime): String {
        val features = JSONArray()
        sites.forEach { site ->
            val live = site.live
            features.put(
                JSONObject()
                    .put("type", "Feature")
                    .put("id", site.id)
                    .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(site.longitude).put(site.latitude)))
                    .put(
                        "properties",
                        JSONObject()
                            .put("sensor", site.name)
                            .put("label", if (live == null) site.name else "${site.name}\n${line(live, now)}")
                            .put("stale", live != null && !live.fresh),
                    )
            )
        }
        return JSONObject().put("type", "FeatureCollection").put("features", features).toString()
    }
}
