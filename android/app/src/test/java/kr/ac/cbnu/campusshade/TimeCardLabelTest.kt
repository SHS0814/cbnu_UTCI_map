package kr.ac.cbnu.campusshade

import kr.ac.cbnu.campusshade.ui.TimeCardLabel
import kr.ac.cbnu.campusshade.ui.TimeCardLabel.Change
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeCardLabelTest {
    private fun run(vararg changes: Change): Boolean =
        changes.fold(true) { following, change -> TimeCardLabel.followsNow(following, change) }

    @Test fun startAndNowButtonFollowNow() {
        // 앱 시작은 setToCurrentTime → NOW, 슬라이더 위치는 코드가 맞춘다.
        assertTrue(run(Change.NOW, Change.SLIDER_BY_CODE))
        assertTrue(run(Change.SLIDER_BY_USER, Change.NOW, Change.SLIDER_BY_CODE))
    }

    @Test fun sliderOrDateAloneMakesItSelected() {
        assertFalse(run(Change.NOW, Change.SLIDER_BY_USER))
        assertFalse(run(Change.NOW, Change.DATE_PICKED))
        // 날짜만 바꾸고 뒤이은 코드 쪽 슬라이더 변화가 있어도 '선택 시각' 그대로
        assertFalse(run(Change.NOW, Change.DATE_PICKED, Change.SLIDER_BY_CODE))
    }

    @Test fun backToNowAfterPickingADate() {
        assertTrue(run(Change.DATE_PICKED, Change.SLIDER_BY_USER, Change.NOW))
    }

    @Test fun labels() {
        assertEquals(R.string.time_now, TimeCardLabel.label(true))
        assertEquals(R.string.time_selected, TimeCardLabel.label(false))
    }
}
