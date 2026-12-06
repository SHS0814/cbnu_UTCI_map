package kr.ac.cbnu.campusshade.timetable

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class EntryTimeSheetTest {
    private val sunday = LocalDate.of(2026, 12, 6)

    @Test fun onceUsesItsDate() {
        val d = LocalDate.of(2027, 3, 2)
        assertEquals(d, EntryTimeSheet.skyDate(d, 1, sunday))
    }

    @Test fun weeklyUsesNextMatchingDayFromToday() {
        assertEquals(sunday, EntryTimeSheet.skyDate(null, 7, sunday))
        assertEquals(LocalDate.of(2026, 12, 7), EntryTimeSheet.skyDate(null, 1, sunday))
        assertEquals(LocalDate.of(2026, 12, 12), EntryTimeSheet.skyDate(null, 6, sunday))
    }

    @Test fun nowRoundsToFiveMinutesWithinTheSlider() {
        assertEquals(9 * 60 + 5, EntryTimeSheet.nowRounded(LocalTime.of(9, 3)))
        assertEquals(9 * 60, EntryTimeSheet.nowRounded(LocalTime.of(9, 2)))
        assertEquals(23 * 60 + 55, EntryTimeSheet.nowRounded(LocalTime.of(23, 59)))
    }
}
