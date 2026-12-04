package kr.ac.cbnu.campusshade

import java.text.NumberFormat
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Where one campus environment sensor stands, from a /api/sensors feature.
 * Every field but the name and position is optional: the server only adds what
 * scripts/build_sensor_sites.py found in the sensor's record.
 */
data class SensorSite(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val recordStart: OffsetDateTime? = null,
    val recordEnd: OffsetDateTime? = null,
    /** Readings in the record the position was taken from. */
    val readings: Long? = null,
    /** Share of readings that passed the quality checks, in percent. */
    val tempOkPct: Double? = null,
    val co2OkPct: Double? = null,
    /** The latest live reading (/api/sensors "reading"); null when the server has none. */
    val reading: SensorReading? = null,
    /** The course sensor server's live value, fetched by the phone (LiveSensors); null when there is none. */
    val live: LiveSensor? = null,
)

/**
 * One sensor's latest live reading. [tempC] is [tempRawC] minus the sensor's
 * night offset [offsetC], so it is always an estimate (the case warms in sun).
 */
data class SensorReading(
    val tempC: Double,
    val measuredAt: OffsetDateTime? = null,
    val fresh: Boolean = true,
    val tempRawC: Double? = null,
    val offsetC: Double? = null,
)

/** Parsing and display rows for the sensor sheet. Pure Kotlin so it can be unit tested. */
object SensorInfo {
    const val PLACEHOLDER = "—"
    private val SEOUL = ZoneId.of("Asia/Seoul")
    private val MONTH_DAY = DateTimeFormatter.ofPattern("MM/dd")
    private val MONTH_DAY_TIME = DateTimeFormatter.ofPattern("MM/dd HH:mm")

    /**
     * The sensor from a feature's [featureId] and [properties] (JSON values as
     * Kotlin ones, null for JSON null), at [latitude], [longitude]; null when it
     * has neither an id nor a name.
     */
    fun parse(featureId: String?, properties: Map<String, Any?>, latitude: Double, longitude: Double): SensorSite? {
        val name = (properties["sensor"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val id = featureId?.trim()?.takeIf { it.isNotEmpty() } ?: name ?: return null
        return SensorSite(
            id = id,
            name = name ?: id,
            latitude = latitude,
            longitude = longitude,
            recordStart = time(properties["start"]),
            recordEnd = time(properties["end"]),
            readings = (properties["readings"] as? Number)?.toLong(),
            tempOkPct = (properties["temp_ok_pct"] as? Number)?.toDouble(),
            co2OkPct = (properties["co2_ok_pct"] as? Number)?.toDouble(),
            reading = parseReading(properties["reading"]),
        )
    }

    /**
     * A "reading" value as a map (JSON object, JSON null as null); null when it is
     * missing, not an object, or has no finite temp_c.
     */
    fun parseReading(value: Any?): SensorReading? {
        val reading = value as? Map<*, *> ?: return null
        val tempC = number(reading["temp_c"]) ?: return null
        return SensorReading(
            tempC = tempC,
            measuredAt = time(reading["measured_at"]),
            fresh = reading["fresh"] as? Boolean ?: true,
            tempRawC = number(reading["temp_raw_c"]),
            offsetC = number(reading["offset_c"]),
        )
    }

    private fun number(value: Any?): Double? = (value as? Number)?.toDouble()?.takeIf { it.isFinite() }

    private fun time(value: Any?): OffsetDateTime? =
        (value as? String)?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }

    /** The tapped sensor: by feature id first, then by its "sensor" name. */
    fun find(sites: List<SensorSite>, featureId: String?, name: String?): SensorSite? =
        sites.firstOrNull { featureId != null && it.id == featureId }
            ?: sites.firstOrNull { name != null && it.name == name }

    /**
     * Measurement rows: the estimated air temperature and when it was measured,
     * or [PLACEHOLDER]s when there is no [reading].
     */
    fun readingRows(reading: SensorReading?): List<Pair<String, String>> {
        if (reading == null) {
            return listOf("기온" to PLACEHOLDER, "습도" to PLACEHOLDER, "CO₂" to PLACEHOLDER, "측정 시각" to PLACEHOLDER)
        }
        val measured = reading.measuredAt?.atZoneSameInstant(SEOUL)?.format(MONTH_DAY_TIME) ?: PLACEHOLDER
        return listOf(
            "추정 기온" to celsius(reading.tempC),
            "측정 시각" to if (reading.fresh) measured else "$measured (지난 값)",
        )
    }

    /**
     * The line under the rows for a [reading]: how the estimate was made. Null
     * without a reading, where the sheet keeps its "준비 중" text.
     */
    fun readingNote(reading: SensorReading?): String? {
        reading ?: return null
        val raw = reading.tempRawC
        val offset = reading.offsetC
        val how = if (raw != null && offset != null) {
            "센서 값 ${celsius(raw)}에서 밤 오프셋 ${celsius(offset)}를 뺀 추정치예요."
        } else {
            "센서 값을 보정한 추정치예요."
        }
        return "$how 맑은 낮에는 1~2°C 높게 나올 수 있어요."
    }

    /**
     * The sensor tab's line under a site's name: the live value "15° · CO₂ 400 · 3분 전"
     * when the phone got one, else "추정 23.4°C · 12/04 14:20" or "최근 값 없음".
     */
    fun listLine(site: SensorSite, now: LocalDateTime = LocalDateTime.now(SEOUL)): String {
        site.live?.let { live -> return LiveSensors.line(live, now) + if (live.fresh) "" else " (지난 값)" }
        val reading = site.reading ?: return "최근 값 없음"
        val measured = reading.measuredAt?.atZoneSameInstant(SEOUL)?.format(MONTH_DAY_TIME)
        return listOfNotNull("추정 ${celsius(reading.tempC)}", measured?.let { if (reading.fresh) it else "$it (지난 값)" })
            .joinToString(" · ")
    }

    /** True when the site's live value is an old one (the sensor server's fresh=false): shown greyed. */
    fun isStale(site: SensorSite): Boolean = site.live?.fresh == false

    /** The sheet's rows for a live value from the sensor server. */
    fun liveRows(live: LiveSensor, now: LocalDateTime = LocalDateTime.now(SEOUL)): List<Pair<String, String>> {
        val time = LiveSensors.ago(live.time, now) ?: PLACEHOLDER
        return listOf(
            "기온" to (live.tempC?.let { "$it°" } ?: PLACEHOLDER),
            "CO₂" to (live.co2?.let { "$it ppm" } ?: PLACEHOLDER),
            "측정 시각" to if (live.fresh) time else "$time (지난 값)",
        )
    }

    const val LIVE_NOTE = "센서 서버의 실시간 값이에요. 기온은 1°C 단위(정수)로만 와요."

    private fun celsius(value: Double): String = "%.1f°C".format(Locale.ROOT, value)

    /** Rows about the site, only for what the server sent. */
    fun siteRows(site: SensorSite): List<Pair<String, String>> {
        val rows = mutableListOf("센서 ID" to site.id)
        rows += "위치" to "%.5f, %.5f".format(Locale.ROOT, site.latitude, site.longitude)
        val start = site.recordStart?.atZoneSameInstant(SEOUL)?.format(MONTH_DAY)
        val end = site.recordEnd?.atZoneSameInstant(SEOUL)?.format(MONTH_DAY)
        if (start != null || end != null) rows += "기록 기간" to "${start ?: "?"} ~ ${end ?: "?"}"
        site.readings?.let { rows += "기록 수" to NumberFormat.getIntegerInstance(Locale.KOREA).format(it) + "건" }
        site.tempOkPct?.let { rows += "기온 정상 비율" to percent(it) }
        site.co2OkPct?.let { rows += "CO₂ 정상 비율" to percent(it) }
        return rows
    }

    private fun percent(value: Double): String =
        if (value % 1.0 == 0.0) "%.0f%%".format(Locale.ROOT, value) else "%.1f%%".format(Locale.ROOT, value)
}
