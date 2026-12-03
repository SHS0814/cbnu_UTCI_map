package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteStyleTest {
    @Test fun lineWidthsAreWalkwayThinAndGrowWithZoom() {
        assertEquals(2.5f, RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 15f), 1e-4f)
        assertEquals(4f, RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 18f), 1e-4f)
        assertEquals(4f, RouteStyle.widthAt(RouteStyle.CASING_WIDTH, 15f), 1e-4f)
        assertEquals(6.5f, RouteStyle.widthAt(RouteStyle.CASING_WIDTH, 18f), 1e-4f)
        // Clamped outside the stops.
        assertEquals(2.5f, RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 12f), 1e-4f)
        assertEquals(4f, RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 20f), 1e-4f)
        // Exponential: below the straight-line midpoint halfway through.
        val mid = RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 16.5f)
        assertTrue(mid > 2.5f && mid < 3.25f)
        // Base 1 is linear.
        assertEquals(3.25f, RouteStyle.widthAt(RouteStyle.LINE_WIDTH, 16.5f, base = 1f), 1e-4f)
        // The casing always shows around the line, and both stay thinner than the old 5 / 9.
        for (z in listOf(14f, 15f, 16f, 17f, 18f, 19f)) {
            val line = RouteStyle.widthAt(RouteStyle.LINE_WIDTH, z)
            val casing = RouteStyle.widthAt(RouteStyle.CASING_WIDTH, z)
            assertTrue(casing > line)
            assertTrue(line < 5f && casing < 9f)
        }
    }

    @Test fun casingIsHalfTransparentWhite() {
        val alpha = RouteStyle.CASING_COLOR ushr 24
        assertTrue(alpha in 0x60..0xE0)
        assertEquals(0xFFFFFF, RouteStyle.CASING_COLOR and 0xFFFFFF)
    }

    @Test fun pinIsTouchedOnItsHeadAndStemNotBelowTheTip() {
        val d = 2f // density
        val tipX = 500f
        val tipY = 800f
        val headY = tipY - RouteStyle.PIN_HEAD_ABOVE_TIP_DP * d
        // Head centre: distance 0.
        assertEquals(0f, RouteStyle.pinTouchDistance(tipX, tipY, tipX, headY, d)!!, 1e-3f)
        // Top of the head and a bit beyond.
        assertNotNull(RouteStyle.pinTouchDistance(tipX, tipY, tipX, headY - 20 * d, d))
        // On the stem just above the tip.
        assertNotNull(RouteStyle.pinTouchDistance(tipX, tipY, tipX, tipY - 2 * d, d))
        // Well below the tip (where a round dot's hit area used to reach) misses.
        assertNull(RouteStyle.pinTouchDistance(tipX, tipY, tipX, tipY + 20 * d, d))
        // Far to the side misses.
        assertNull(RouteStyle.pinTouchDistance(tipX, tipY, tipX + 40 * d, headY, d))
        // Far above misses.
        assertNull(RouteStyle.pinTouchDistance(tipX, tipY, tipX, headY - 40 * d, d))
    }

    @Test fun nearerHeadWins() {
        val d = 1f
        val a = RouteStyle.pinTouchDistance(100f, 100f, 100f, 80f, d)!!
        val b = RouteStyle.pinTouchDistance(100f, 110f, 100f, 80f, d)!!
        assertTrue(a < b)
    }

    @Test fun grabbingTheHeadKeepsTheTipBelowTheFinger() {
        // The drag keeps the offset from the touch to the tip, so a finger on the
        // head leaves the tip where it was relative to it: below, not under, the finger.
        val d = 2f
        val tipY = 800f
        val headY = tipY - RouteStyle.PIN_HEAD_ABOVE_TIP_DP * d
        assertNotNull(RouteStyle.pinTouchDistance(500f, tipY, 500f, headY, d))
        assertTrue(tipY - headY > RouteStyle.PIN_HEAD_RADIUS_DP * d)
    }
}
