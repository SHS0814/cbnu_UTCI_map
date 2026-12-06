package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class SunMoonTest {
    private fun kst(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = ZonedDateTime.of(y, m, d, h, min, 0, 0, SunMoon.SEOUL)

    // Reference values from backend/app/services/solar.py (astral 3.2) at the campus.
    @Test fun sunMatchesBackend() {
        val cases = listOf(
            Triple(kst(2026, 6, 21, 12, 30), 76.80708669519258, 178.07015665904137),
            Triple(kst(2026, 12, 21, 8, 0), 3.1273444390451886, 122.26085768943682),
            Triple(kst(2026, 9, 23, 18, 0), 4.621318529224766, 266.5062424905643),
            Triple(kst(2026, 3, 20, 6, 30), -1.5390829014429244, 89.0650742902459),
            Triple(kst(2026, 12, 3, 15, 0), 20.21629447026183, 219.41155933993),
        )
        for ((time, alt, az) in cases) {
            val sun = SunMoon.sun(time)
            assertEquals("altitude $time", alt, sun.altitude, 0.5)
            assertEquals("azimuth $time", az, sun.azimuth, 0.5)
        }
    }

    // astral.sun.sunrise / sunset at the campus, Asia/Seoul.
    @Test fun sunriseSunsetMatchBackend() {
        val cases = listOf(
            Triple(LocalDate.of(2026, 6, 21), LocalTime.of(5, 12, 6), LocalTime.of(19, 51, 44)),
            Triple(LocalDate.of(2026, 12, 21), LocalTime.of(7, 38, 39), LocalTime.of(17, 17, 29)),
            Triple(LocalDate.of(2026, 9, 23), LocalTime.of(6, 18, 42), LocalTime.of(18, 26, 5)),
        )
        for ((date, rise, set) in cases) {
            val (r, s) = SunMoon.sunriseSunset(date)
            assertNotNull(r); assertNotNull(s)
            assertTrue("sunrise $date ${r!!.toLocalTime()}", Duration.between(rise, r.toLocalTime()).abs().toMinutes() <= 2)
            assertTrue("sunset $date ${s!!.toLocalTime()}", Duration.between(set, s.toLocalTime()).abs().toMinutes() <= 2)
        }
    }

    // 2026 new moons (Feb 17, Aug 12, Dec 9) and full moons (Mar 3, Aug 28, Dec 24), KST dates;
    // the same days astral.moon.phase gives ~0 and ~14 for. ±1 day: the darkest/brightest
    // day in a 5-day window must be within a day of the listed date.
    @Test fun moonPhaseMatchesKnownDates() {
        fun extreme(date: LocalDate, full: Boolean): LocalDate =
            (-2L..2L).map { date.plusDays(it) }.maxBy {
                val k = SunMoon.moon(it.atTime(12, 0).atZone(SunMoon.SEOUL)).illuminated
                if (full) k else -k
            }
        for (d in listOf(LocalDate.of(2026, 2, 17), LocalDate.of(2026, 8, 12), LocalDate.of(2026, 12, 9))) {
            val found = extreme(d, full = false)
            assertTrue("new moon $d -> $found", Duration.between(d.atStartOfDay(), found.atStartOfDay()).abs().toDays() <= 1)
            assertTrue(SunMoon.moon(d.atTime(12, 0).atZone(SunMoon.SEOUL)).illuminated < 0.05)
        }
        for (d in listOf(LocalDate.of(2026, 3, 3), LocalDate.of(2026, 8, 28), LocalDate.of(2026, 12, 24))) {
            val found = extreme(d, full = true)
            assertTrue("full moon $d -> $found", Duration.between(d.atStartOfDay(), found.atStartOfDay()).abs().toDays() <= 1)
            assertTrue(SunMoon.moon(d.atTime(12, 0).atZone(SunMoon.SEOUL)).illuminated > 0.95)
        }
    }

    @Test fun waxingBeforeFullWaningAfter() {
        assertTrue(SunMoon.moon(kst(2026, 12, 17, 18)).waxing)
        assertTrue(!SunMoon.moon(kst(2026, 12, 31, 6)).waxing)
    }

    // A winter full moon culminates high in the south around 1 a.m. KST (127.5° E) and is down at noon.
    @Test fun fullMoonPosition() {
        val night = (0L until 7 * 6).map { kst(2026, 12, 24, 21).plusMinutes(10 * it) }
        val top = night.maxBy { SunMoon.moon(it).altitude }
        val moon = SunMoon.moon(top)
        assertEquals("culmination ${top.toLocalTime()}", 180.0, moon.azimuth, 5.0)
        assertEquals(76.0, moon.altitude, 4.0)
        assertTrue("culmination ${top.toLocalTime()}", top.hour == 23 || top.hour < 3)
        assertTrue(SunMoon.moon(kst(2026, 12, 24, 12)).altitude < 0)
    }
}
