package kr.ac.cbnu.campusshade.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The map-picked point ('지도에서 고르기') in the file and across a re-import. */
class TimetablePointTest {
    private fun cls(id: String, title: String, day: Int, start: Int, source: EntrySource = EntrySource.IMPORTED, building: String? = null, manual: Boolean = false) =
        Entry(id, title, EntryKind.CLASS, day, null, start, start + 75, "N13-201", building, source, null, manual)

    @Test
    fun oldFileWithoutPointStillLoads() {
        // 좌표가 생기기 전의 파일
        val old = """{"version":1,"entries":[{"id":"a","title":"자료구조","kind":"CLASS","day":1,"start":540,"end":615,""" +
            """"place":"E8-1-101","building":"E8-1","source":"IMPORTED","buildingManual":false}]}"""
        val entries = TimetableJson.read(old)
        assertEquals(1, entries.size)
        assertEquals("E8-1", entries[0].buildingCode)
        assertNull(entries[0].lat)
        assertNull(entries[0].lon)
    }

    @Test
    fun pointRoundTrips() {
        val entries = listOf(
            cls("p", "스터디", 3, 600, EntrySource.MANUAL, manual = true).copy(lat = 36.6291, lon = 127.4552),
            cls("b", "경영", 2, 630, building = "N13", manual = true).copy(lat = 36.63, lon = 127.457),
            cls("n", "없음", 4, 700),
        )
        assertEquals(entries, TimetableJson.read(TimetableJson.write(entries)))
        // 하나만 있으면 버린다
        val half = """{"entries":[{"id":"x","title":"t","day":1,"start":1,"end":2,"lat":36.6}]}"""
        assertNull(TimetableJson.read(half).single().lat)
    }

    @Test
    fun reimportKeepsManualPoint() {
        val current = listOf(
            cls("a", "자료구조", 1, 540, manual = true).copy(lat = 36.6291, lon = 127.4552),
            cls("b", "경영학", 2, 630, building = "S4-1"),
        )
        val imported = listOf(cls("n1", "자료구조", 1, 540, building = "E8-2"), cls("n2", "경영학", 2, 630, building = "N13"))
        val merged = TimetableMerge.reimport(current, imported).associateBy { it.id }
        val a = merged.getValue("a")
        // 지도에서 고른 곳(건물 없음)은 그대로: 가져온 건물로 바뀌지 않는다
        assertNull(a.buildingCode)
        assertEquals(36.6291, a.lat!!, 0.0)
        assertEquals(127.4552, a.lon!!, 0.0)
        assertTrue(a.buildingManual)
        assertEquals("N13", merged.getValue("b").buildingCode)
        assertNull(merged.getValue("b").lat)
    }
}
