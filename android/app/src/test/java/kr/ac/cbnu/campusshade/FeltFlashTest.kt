package kr.ac.cbnu.campusshade

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeltFlashTest {
    @Test
    fun flashesOnlyWhenAsked() {
        val f = FeltFlash()
        assertFalse(f.onValue(0, true))
        assertTrue(f.onRequest(10, true))
        // 값이 계속 와도 다시 켜지지 않는다
        assertFalse(f.onValue(20, true))
    }

    @Test
    fun waitsForTheFirstValueAfterAPress() {
        val f = FeltFlash()
        assertFalse(f.onRequest(0, false))
        assertFalse(f.onValue(1_000, false))
        assertTrue(f.onValue(2_000, true))
        assertFalse(f.onValue(3_000, true))
    }

    @Test
    fun givesUpAfterTheWait() {
        val f = FeltFlash()
        f.onRequest(0, false)
        assertFalse(f.onValue(FeltFlash.WAIT_MS + 1, true))
        assertFalse(f.onValue(FeltFlash.WAIT_MS + 2, true))
    }
}
