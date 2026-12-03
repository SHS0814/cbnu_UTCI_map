package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeduperTest {
    @Test fun samePacketIsTakenOnce() {
        val d = Deduper()
        assertTrue(d.firstTime("sensor 05", 100))
        assertFalse(d.firstTime("sensor 05", 100))
        assertFalse(d.firstTime("sensor 05", 100))
    }

    @Test fun newTimestampOrOtherSensorIsNew() {
        val d = Deduper()
        assertTrue(d.firstTime("sensor 05", 100))
        assertTrue(d.firstTime("sensor 05", 110))
        assertTrue(d.firstTime("sensor 06", 100))
    }

    @Test fun keepsOnlyTheNewestKeys() {
        val d = Deduper(capacity = 3)
        for (ts in 1L..4L) assertTrue(d.firstTime("sensor 01", ts))
        assertEquals(3, d.size)
        assertTrue("oldest key was evicted", d.firstTime("sensor 01", 1))
        assertFalse(d.firstTime("sensor 01", 4))
    }

    @Test fun forgetAllowsAgain() {
        val d = Deduper()
        d.firstTime("sensor 01", 5)
        d.forget("sensor 01", 5)
        assertTrue(d.firstTime("sensor 01", 5))
    }
}
