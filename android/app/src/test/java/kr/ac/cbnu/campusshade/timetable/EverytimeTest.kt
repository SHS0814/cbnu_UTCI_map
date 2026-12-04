package kr.ac.cbnu.campusshade.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EverytimeTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.getResource("/everytime/$name")) { name }.readText()

    @Test
    fun identifierFromShareLinks() {
        assertEquals("AbCdEf123", Everytime.identifier("https://everytime.kr/@AbCdEf123"))
        assertEquals("AbCdEf123", Everytime.identifier("everytime.kr/@AbCdEf123"))
        assertEquals("AbCdEf123", Everytime.identifier("http://everytime.kr/@AbCdEf123/"))
        assertEquals("AbCdEf123", Everytime.identifier("  https://everytime.kr/@AbCdEf123?utm=share#x "))
        assertEquals("AbCdEf123", Everytime.identifier("https://m.everytime.kr/@AbCdEf123"))
        assertEquals("AbCdEf123", Everytime.identifier("@AbCdEf123"))
    }

    @Test
    fun identifierRejectsOtherText() {
        assertNull(Everytime.identifier(""))
        assertNull(Everytime.identifier("https://example.com/@AbCdEf123"))
        assertNull(Everytime.identifier("https://evileverytime.kr/@AbCdEf123"))
        assertNull(Everytime.identifier("https://everytime.kr/timetable"))
        assertNull(Everytime.identifier("https://everytime.kr/@AbCd/extra"))
        assertNull(Everytime.identifier("https://everytime.kr/@a b"))
    }

    @Test
    fun fiveMinuteUnitsAndDays() {
        assertEquals(9 * 60, Everytime.unitsToMinutes(108))
        assertEquals(10 * 60 + 30, Everytime.unitsToMinutes(126))
        assertEquals(0, Everytime.unitsToMinutes(0))
        assertEquals(24 * 60, Everytime.unitsToMinutes(288))
        assertEquals(1, Everytime.dayOfWeek(0))
        assertEquals(7, Everytime.dayOfWeek(6))
    }

    @Test
    fun parsesFixture() {
        val result = Everytime.parse(fixture("table.xml")) as Everytime.Result.Ok
        assertEquals(4, result.meetings.size)
        val first = result.meetings[0]
        assertEquals("가짜 자료구조", first.title)
        assertEquals("홍길동", first.professor)
        assertEquals(1, first.dayOfWeek)
        assertEquals(9 * 60, first.startMinute)
        assertEquals(10 * 60 + 30, first.endMinute)
        assertEquals("E8-1-101(44-101)", first.place)
        assertEquals(listOf(2, 4), result.meetings.filter { it.title == "가짜 경영학원론" }.map { it.dayOfWeek })
        assertEquals(6, result.meetings.last().dayOfWeek)
        assertEquals("", result.meetings.last().place)
    }

    @Test
    fun privateLinkEmptyTableAndBrokenXml() {
        assertEquals(Everytime.Result.NotFound, Everytime.parse(fixture("not_found.xml")))
        assertEquals(Everytime.Result.Empty, Everytime.parse(fixture("empty.xml")))
        assertTrue(Everytime.parse("<html>blocked</html>") is Everytime.Result.BadFormat)
        assertTrue(Everytime.parse("not xml") is Everytime.Result.BadFormat)
        assertTrue(
            Everytime.parse("<response><table><subject><name value=\"x\"/><time><data day=\"9\" starttime=\"1\" endtime=\"2\"/></time></subject></table></response>")
                is Everytime.Result.BadFormat
        )
    }

    @Test
    fun meetingsBecomeImportedEntries() {
        val meetings = (Everytime.parse(fixture("table.xml")) as Everytime.Result.Ok).meetings
        var n = 0
        val entries = Everytime.toEntries(meetings, matchBuilding = { if (it.startsWith("N13")) "N13" else null }, newId = { "id${n++}" })
        assertEquals(listOf("id0", "id1", "id2", "id3"), entries.map { it.id })
        assertTrue(entries.all { it.source == EntrySource.IMPORTED && it.kind == EntryKind.CLASS && it.date == null })
        assertEquals("N13", entries[1].buildingCode)
        assertNull(entries[0].buildingCode)
        assertNull(entries[3].buildingCode)
        assertNull(entries[2].note)
    }
}
