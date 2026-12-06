package kr.ac.cbnu.campusshade.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TimetableDataTest {
    private fun cls(id: String, title: String, day: Int, start: Int, source: EntrySource = EntrySource.IMPORTED, building: String? = null, manual: Boolean = false) =
        Entry(id, title, EntryKind.CLASS, day, null, start, start + 75, "N13-201", building, source, null, manual)

    @Test
    fun reimportReplacesImportedKeepsManual() {
        val current = listOf(
            cls("a", "자료구조", 1, 540, building = "E8-1"),
            cls("b", "경영학", 2, 630, building = "S4-1", manual = true),
            cls("c", "사라진 과목", 3, 600),
            Entry("m", "동아리", EntryKind.EVENT, 5, null, 1080, 1200, source = EntrySource.MANUAL),
        )
        val imported = listOf(
            cls("n1", "자료구조", 1, 540, building = "E8-2"),
            cls("n2", "경영학", 2, 630, building = "N13"),
            cls("n3", "새 과목", 4, 720),
        )
        val merged = TimetableMerge.reimport(current, imported)
        assertEquals(listOf("m", "a", "b", "n3"), merged.map { it.id })
        // 자동으로 붙은 건물은 새로 가져온 값으로, 손으로 고친 건물은 그대로
        assertEquals("E8-2", merged.first { it.id == "a" }.buildingCode)
        assertEquals("S4-1", merged.first { it.id == "b" }.buildingCode)
        assertTrue(merged.first { it.id == "b" }.buildingManual)
        assertFalse(merged.any { it.title == "사라진 과목" })
    }

    @Test
    fun reimportIntoEmpty() {
        val merged = TimetableMerge.reimport(emptyList(), listOf(cls("x", "a", 1, 540)))
        assertEquals(listOf("x"), merged.map { it.id })
    }

    @Test
    fun jsonRoundTrip() {
        val entries = listOf(
            cls("a", "자료구조", 1, 540, building = "E8-1", manual = true).copy(note = "홍길동"),
            Entry("e", "시험", EntryKind.EVENT, null, LocalDate.of(2026, 12, 10), 600, 660, "", null, EntrySource.MANUAL),
        )
        assertEquals(entries, TimetableJson.read(TimetableJson.write(entries)))
        assertEquals(emptyList<Entry>(), TimetableJson.read("garbage"))
    }

    // 2026-12-07 is a Monday.
    private val monday = LocalDate.of(2026, 12, 7)

    @Test
    fun nextEntryWithinThreeHours() {
        val entries = listOf(cls("late", "오후", 1, 15 * 60), cls("soon", "오전", 1, 10 * 60 + 30), cls("tue", "화", 2, 9 * 60))
        val pick = NextClass.pick(entries, monday.atTime(9, 0))!!
        assertEquals("soon", pick.entry.id)
        assertFalse(pick.inProgress)
        // 3시간 넘게 남으면 없음
        assertNull(NextClass.pick(listOf(cls("late", "오후", 1, 15 * 60)), monday.atTime(11, 59)))
        assertEquals("late", NextClass.pick(listOf(cls("late", "오후", 1, 15 * 60)), monday.atTime(12, 0))!!.entry.id)
    }

    @Test
    fun inProgressUntilTenMinutesAfterStart() {
        val entries = listOf(cls("now", "지금", 1, 10 * 60), cls("next", "다음", 1, 11 * 60))
        val at = { h: Int, m: Int -> NextClass.pick(entries, LocalDateTime.of(monday, java.time.LocalTime.of(h, m))) }
        assertEquals("now", at(10, 0)!!.entry.id)
        assertTrue(at(10, 10)!!.inProgress)
        assertEquals("next", at(10, 11)!!.entry.id)
        assertFalse(at(10, 11)!!.inProgress)
    }

    @Test
    fun oneOffEventOnlyOnItsDate() {
        val event = Entry("e", "면담", EntryKind.EVENT, null, monday, 14 * 60, 15 * 60)
        assertEquals("e", NextClass.pick(listOf(event), monday.atTime(13, 0))!!.entry.id)
        assertNull(NextClass.pick(listOf(event), monday.plusWeeks(1).atTime(13, 0)))
    }

    @Test
    fun cardLabel() {
        val pick = NextClass.Pick(cls("a", "경영", 1, 10 * 60 + 30), false)
        assertEquals("다음 일정 10:30 경영대학 본관 (N13) · 걸어서 6분", NextClass.label(pick, "경영대학 본관 (N13)", 6, 3))
        assertEquals("다음 일정 10:30 경영대학 본관 (N13) · 약 3분", NextClass.label(pick, "경영대학 본관 (N13)", null, 3))
        assertEquals("진행 중 10:30", NextClass.label(pick.copy(inProgress = true), null, null, null))
        assertEquals(2, NextClass.estimateMinutes(100.0))
        assertEquals(1, NextClass.estimateMinutes(0.0))
    }
}
