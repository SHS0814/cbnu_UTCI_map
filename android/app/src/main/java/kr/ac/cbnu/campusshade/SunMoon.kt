package kr.ac.cbnu.campusshade

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * Where the sun and moon are in the campus sky, without any library.
 *
 * The sun follows the NOAA solar equations (the same model the backend's
 * astral library uses, refraction included), good to about 0.1°. The moon is
 * the Astronomical Almanac's low-precision series (about 0.3° in longitude),
 * with the parallax correction for an observer on the ground. Azimuth is
 * measured from north, clockwise.
 */
object SunMoon {
    // backend/app/config.py campus_latitude / campus_longitude
    const val CAMPUS_LATITUDE = 36.6282
    const val CAMPUS_LONGITUDE = 127.4567
    val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")

    /** Apparent altitude (with refraction) and azimuth in degrees. */
    data class Position(val altitude: Double, val azimuth: Double)

    /** The moon's place and how much of it is lit (0 new … 1 full). */
    data class Moon(val altitude: Double, val azimuth: Double, val illuminated: Double, val waxing: Boolean)

    fun sun(time: ZonedDateTime, lat: Double = CAMPUS_LATITUDE, lon: Double = CAMPUS_LONGITUDE): Position {
        val jd = julianDay(time.toInstant())
        val (ra, dec) = sunEquatorial(jd)
        val (alt, az) = horizontal(jd, ra, dec, lat, lon)
        return Position(alt + refraction(alt), az)
    }

    /** Sunrise and sunset on [date] in Seoul time (upper limb at the horizon), null in polar day/night. */
    fun sunriseSunset(
        date: LocalDate,
        lat: Double = CAMPUS_LATITUDE,
        lon: Double = CAMPUS_LONGITUDE,
        zone: ZoneId = SEOUL,
    ): Pair<ZonedDateTime?, ZonedDateTime?> {
        val start = date.atStartOfDay(zone)
        fun height(minutes: Double): Double {
            val jd = julianDay(start.toInstant().plusMillis((minutes * 60_000).toLong()))
            val (ra, dec) = sunEquatorial(jd)
            return horizontal(jd, ra, dec, lat, lon).first - SUNRISE_ALTITUDE
        }
        var rise: ZonedDateTime? = null
        var set: ZonedDateTime? = null
        val step = 10.0
        var t = 0.0
        var prev = height(t)
        while (t < 24 * 60) {
            val next = height(t + step)
            if (prev < 0 && next >= 0 && rise == null) rise = start.plusSeconds((bisect(::height, t, t + step) * 60).toLong())
            if (prev >= 0 && next < 0 && set == null) set = start.plusSeconds((bisect(::height, t, t + step) * 60).toLong())
            prev = next
            t += step
        }
        return rise to set
    }

    fun moon(time: ZonedDateTime, lat: Double = CAMPUS_LATITUDE, lon: Double = CAMPUS_LONGITUDE): Moon {
        val jd = julianDay(time.toInstant())
        val t = (jd - J2000) / 36525.0
        val lambda = norm(
            218.32 + 481267.881 * t +
                6.29 * sind(134.9 + 477198.85 * t) - 1.27 * sind(259.2 - 413335.38 * t) +
                0.66 * sind(235.7 + 890534.23 * t) + 0.21 * sind(269.9 + 954397.70 * t) -
                0.19 * sind(357.5 + 35999.05 * t) - 0.11 * sind(186.6 + 966404.05 * t),
        )
        val beta = 5.13 * sind(93.3 + 483202.03 * t) + 0.28 * sind(228.2 + 960400.87 * t) -
            0.28 * sind(318.3 + 6003.18 * t) - 0.17 * sind(217.6 - 407332.20 * t)
        val parallax = 0.9508 + 0.0518 * cosd(134.9 + 477198.85 * t) + 0.0095 * cosd(259.2 - 413335.38 * t) +
            0.0078 * cosd(235.7 + 890534.23 * t) + 0.0028 * cosd(269.9 + 954397.70 * t)

        val eps = obliquity(t)
        val ra = deg(atan2(sind(lambda) * cosd(eps) - tand(beta) * sind(eps), cosd(lambda)))
        val dec = deg(asin(sind(beta) * cosd(eps) + cosd(beta) * sind(eps) * sind(lambda)))
        val (geoAlt, az) = horizontal(jd, ra, dec, lat, lon)
        val alt = geoAlt - parallax * cosd(geoAlt)

        val elongation = norm(lambda - sunLongitude(t))
        val cosPsi = cosd(beta) * cosd(elongation)
        return Moon(alt + refraction(alt), az, (1 - cosPsi) / 2, elongation < 180)
    }

    // ---- helpers ----

    private const val J2000 = 2451545.0
    private const val SUNRISE_ALTITUDE = -0.833

    fun julianDay(instant: Instant): Double = instant.toEpochMilli() / 86_400_000.0 + 2440587.5

    private fun obliquity(t: Double): Double =
        23 + (26 + (21.448 - t * (46.815 + t * (0.00059 - t * 0.001813))) / 60) / 60

    /** Apparent ecliptic longitude of the sun. */
    private fun sunLongitude(t: Double): Double {
        val l0 = 280.46646 + t * (36000.76983 + t * 0.0003032)
        val m = 357.52911 + t * (35999.05029 - 0.0001537 * t)
        val c = sind(m) * (1.914602 - t * (0.004817 + 0.000014 * t)) +
            sind(2 * m) * (0.019993 - 0.000101 * t) + sind(3 * m) * 0.000289
        val omega = 125.04 - 1934.136 * t
        return norm(l0 + c - 0.00569 - 0.00478 * sind(omega))
    }

    private fun sunEquatorial(jd: Double): Pair<Double, Double> {
        val t = (jd - J2000) / 36525.0
        val lambda = sunLongitude(t)
        val eps = obliquity(t) + 0.00256 * cosd(125.04 - 1934.136 * t)
        val ra = deg(atan2(cosd(eps) * sind(lambda), cosd(lambda)))
        val dec = deg(asin(sind(eps) * sind(lambda)))
        return ra to dec
    }

    /** Geometric altitude and azimuth (north = 0°, clockwise) of a body at [ra]/[dec]. */
    private fun horizontal(jd: Double, ra: Double, dec: Double, lat: Double, lon: Double): Pair<Double, Double> {
        val t = (jd - J2000) / 36525.0
        val gmst = 280.46061837 + 360.98564736629 * (jd - J2000) + t * t * (0.000387933 - t / 38710000)
        val h = norm(gmst + lon - ra)
        val alt = deg(asin(sind(lat) * sind(dec) + cosd(lat) * cosd(dec) * cosd(h)))
        val az = norm(deg(atan2(sind(h), cosd(h) * sind(lat) - tand(dec) * cosd(lat))) + 180)
        return alt to az
    }

    /** NOAA's atmospheric refraction in degrees for a geometric altitude. */
    private fun refraction(alt: Double): Double {
        if (alt > 85) return 0.0
        val te = tand(alt)
        val seconds = when {
            alt > 5 -> 58.1 / te - 0.07 / (te * te * te) + 0.000086 / Math.pow(te, 5.0)
            alt > -0.575 -> 1735 + alt * (-518.2 + alt * (103.4 + alt * (-12.79 + alt * 0.711)))
            else -> -20.774 / te
        }
        return seconds / 3600
    }

    private fun bisect(f: (Double) -> Double, a0: Double, b0: Double): Double {
        var a = a0
        var b = b0
        val fa = f(a) < 0
        repeat(20) {
            val mid = (a + b) / 2
            if ((f(mid) < 0) == fa) a = mid else b = mid
        }
        return (a + b) / 2
    }

    private fun norm(d: Double) = d - 360 * floor(d / 360)
    private fun rad(d: Double) = d * PI / 180
    private fun deg(r: Double) = r * 180 / PI
    private fun sind(d: Double) = sin(rad(d))
    private fun cosd(d: Double) = cos(rad(d))
    private fun tand(d: Double) = tan(rad(d))
}
