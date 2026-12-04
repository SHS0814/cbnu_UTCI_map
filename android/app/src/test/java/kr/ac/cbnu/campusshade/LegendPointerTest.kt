package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegendPointerTest {
    @Test
    fun bandEdgesSitOnTheStripDividers() {
        assertEquals(1.0 / 6, LegendPointer.fraction(9.0), 1e-9)
        assertEquals(2.0 / 6, LegendPointer.fraction(26.0), 1e-9)
        assertEquals(5.0 / 6, LegendPointer.fraction(46.0), 1e-9)
    }

    @Test
    fun insideABandItMovesLinearly() {
        assertEquals((2 + 0.5) / 6, LegendPointer.fraction(29.0), 1e-9)
    }

    @Test
    fun openEndsAreClamped() {
        assertEquals(0.0, LegendPointer.fraction(-12.0), 1e-9)
        assertEquals(1.0, LegendPointer.fraction(60.0), 1e-9)
        assertTrue(LegendPointer.fraction(Double.NaN).isNaN())
    }
}
