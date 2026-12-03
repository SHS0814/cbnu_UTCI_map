package kr.ac.cbnu.campusshade

import kr.ac.cbnu.campusshade.ui.SkyMotion
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkyMotionTest {
    @Test fun draggingFollowsAtOnce() {
        // 끄는 중에는 작게든 크게든 바로 따라간다.
        assertFalse(SkyMotion.shouldSlide(userDriven = true, fromMinutes = 600f, toMinutes = 601))
        assertFalse(SkyMotion.shouldSlide(userDriven = true, fromMinutes = 0f, toMinutes = 1200))
    }

    @Test fun codeJumpsSlide() {
        // "현재 시각"처럼 코드에서 크게 건너뛸 때만 미끄러진다.
        assertTrue(SkyMotion.shouldSlide(userDriven = false, fromMinutes = 360f, toMinutes = 1275))
        assertTrue(SkyMotion.shouldSlide(userDriven = false, fromMinutes = 1275f, toMinutes = 360))
    }

    @Test fun smallCodeChangesJump() {
        assertFalse(SkyMotion.shouldSlide(userDriven = false, fromMinutes = 600f, toMinutes = 600))
        assertFalse(SkyMotion.shouldSlide(userDriven = false, fromMinutes = 600f, toMinutes = 610))
    }
}
