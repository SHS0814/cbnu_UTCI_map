package kr.ac.cbnu.campusshade.timetable

import org.junit.Assert.assertEquals
import org.junit.Test

class EntryDaysTest {
    private fun ids(): () -> String { var n = 0; return { "new${++n}" } }
    private val base = Entry("e", "스터디", EntryKind.EVENT, 1, null, 600, 660, "N13-201", "N13", EntrySource.IMPORTED, null, true)

    @Test
    fun newEntryOnEveryPickedDay() {
        val out = EntryDays.expand(base.copy(id = "fresh", source = EntrySource.MANUAL), listOf(5, 1, 3), null, ids())
        assertEquals(listOf(1, 3, 5), out.map { it.dayOfWeek })
        assertEquals(listOf("fresh", "new1", "new2"), out.map { it.id })
        out.forEach {
            assertEquals("스터디", it.title); assertEquals(600, it.startMinute); assertEquals(660, it.endMinute)
            assertEquals("N13-201", it.place); assertEquals("N13", it.buildingCode)
        }
    }

    @Test
    fun editKeepsIdOnItsOwnDay() {
        val out = EntryDays.expand(base.copy(dayOfWeek = 3), listOf(1, 3), originalDay = 3, newId = ids())
        assertEquals(listOf("new1" to 1, "e" to 3), out.map { it.id to it.dayOfWeek })
        // 원래 항목은 출처를 그대로, 새로 생긴 요일은 직접 넣은 일정
        assertEquals(EntrySource.IMPORTED, out.first { it.id == "e" }.source)
        assertEquals(EntrySource.MANUAL, out.first { it.id == "new1" }.source)
    }

    @Test
    fun deselectingOwnDayMovesIt() {
        val out = EntryDays.expand(base.copy(dayOfWeek = 1), listOf(4, 2), originalDay = 1, newId = ids())
        assertEquals(listOf("e" to 2, "new1" to 4), out.map { it.id to it.dayOfWeek })
    }

    @Test
    fun singleDayIsJustTheEntry() {
        assertEquals(listOf(base.copy(dayOfWeek = 2)), EntryDays.expand(base, listOf(2), 1, ids()))
        // 날짜 일정을 매주로 바꾸면 첫 요일이 원래 id를 가진다
        val dated = base.copy(dayOfWeek = null, date = java.time.LocalDate.of(2026, 12, 9))
        val out = EntryDays.expand(dated, listOf(3, 6), null, ids())
        assertEquals(listOf("e" to 3, "new1" to 6), out.map { it.id to it.dayOfWeek })
        assertEquals(listOf(null, null), out.map { it.date })
    }
}
