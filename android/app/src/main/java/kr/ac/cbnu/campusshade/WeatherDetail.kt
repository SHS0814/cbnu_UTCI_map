package kr.ac.cbnu.campusshade

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Words and numbers for the "현재 날씨" sheet. Pure Kotlin so it can be unit
 * tested; NaN means "not observed" everywhere, as /api/weather leaves it out.
 */
object WeatherDetail {
    const val UNKNOWN = "--"

    /**
     * Wind words by speed (m/s), upper bounds inclusive, on the Beaufort steps
     * 기상청 uses (0.3–1.5 실바람, 1.6–3.3 남실바람, 5.5–7.9 건들바람,
     * 10.8–13.8 된바람): calm to light air is 약함, a light breeze 보통, up
     * to a fresh breeze 약간 강함, up to a near gale 강함, beyond 매우 강함.
     */
    val WIND_GRADES: List<Pair<Double, String>> = listOf(
        1.5 to "약함",
        3.3 to "보통",
        7.9 to "약간 강함",
        13.8 to "강함",
        Double.POSITIVE_INFINITY to "매우 강함",
    )
    const val CLOUD_DOTS = 10

    private val MONTH_DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")

    /** "오후 9:00 기준" for the observation time in the sheet's title row. */
    fun observedClock(observedAt: LocalDateTime): String {
        val hour12 = (observedAt.hour % 12).let { if (it == 0) 12 else it }
        val half = if (observedAt.hour < 12) "오전" else "오후"
        return "%s %d:%02d 기준".format(Locale.ROOT, half, hour12, observedAt.minute)
    }

    /** "7.9°", one decimal as observed. */
    fun temperature(celsius: Double): String =
        if (celsius.isNaN()) "$UNKNOWN°" else "%.1f°".format(Locale.ROOT, celsius)

    /** "맑음 · 구름 없음": 기상청 하늘상태 and, when clear, how clear. Null when cloud was not observed. */
    fun skyLine(cloudFraction: Double): String? {
        val tenths = cloudTenths(cloudFraction) ?: return null
        return when (Sky.fromCloudFraction(cloudFraction)) {
            Sky.CLEAR -> if (tenths == 0) "맑음 · 구름 없음" else "맑음 · 구름 조금"
            Sky.PARTLY_CLOUDY -> "구름많음"
            Sky.OVERCAST -> "흐림"
            null -> null
        }
    }

    /** "65 %". */
    fun humidity(percent: Double): String =
        if (percent.isNaN()) "$UNKNOWN %" else "%d %%".format(Locale.ROOT, percent.roundToInt())

    /** How full the 0–100 % humidity bar is, 0 to 100. */
    fun humidityBar(percent: Double): Int = if (percent.isNaN()) 0 else percent.roundToInt().coerceIn(0, 100)

    /** "0.7 m/s". */
    fun wind(metresPerSecond: Double): String =
        if (metresPerSecond.isNaN()) "$UNKNOWN m/s" else "%.1f m/s".format(Locale.ROOT, metresPerSecond)

    /** "약함" etc. from [WIND_GRADES]; the speed is rounded to 0.1 m/s as shown. Null when not observed. */
    fun windGrade(metresPerSecond: Double): String? {
        if (metresPerSecond.isNaN()) return null
        val shown = (metresPerSecond.coerceAtLeast(0.0) * 10).roundToInt() / 10.0
        return WIND_GRADES.first { shown <= it.first + 1e-9 }.second
    }

    /** Cloud cover in tenths, 0–10; null when not observed. */
    fun cloudTenths(cloudFraction: Double): Int? =
        if (cloudFraction.isNaN()) null else (cloudFraction * 10).roundToInt().coerceIn(0, 10)

    /** "0 /10". */
    fun cloud(cloudFraction: Double): String = "${cloudTenths(cloudFraction) ?: UNKNOWN} /10"

    /** How many of the [CLOUD_DOTS] dots are filled. */
    fun cloudDots(cloudFraction: Double): Int = cloudTenths(cloudFraction) ?: 0

    /** "청주 ASOS (131) · 12/03 21:00 관측"; without a time, the station alone. */
    fun source(station: String?, observedAt: LocalDateTime?): String? {
        val name = station?.trim()?.takeIf { it.isNotEmpty() }
        val time = observedAt?.format(MONTH_DAY_TIME)?.let { "$it 관측" }
        return listOfNotNull(name, time).takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}
