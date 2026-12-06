package kr.ac.cbnu.campusshade.timetable

import kr.ac.cbnu.campusshade.Building
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NextClassDestinationTest {
    private val n13 = Building("N13", "경영대학", 36.6300, 127.4570)
    private val e81 = Building("E8-1", "전자정보대학 1호관", 36.6250, 127.4580)
    private val buildings = listOf(n13, e81)
    private fun entry(place: String = "", building: String? = null, lat: Double? = null, lon: Double? = null, manual: Boolean = false) =
        Entry("a", "수업", EntryKind.CLASS, 1, null, 600, 675, place, building, EntrySource.MANUAL, null, manual, lat, lon)

    @Test
    fun buildingWins() {
        val d = NextClass.destination(entry("N13-201", "N13", 36.63, 127.457, manual = true), buildings, "지정 위치")!!
        assertEquals(n13, d.building)
        assertEquals("N13 경영대학", d.name)
        assertEquals(36.6300, d.lat, 0.0)
    }

    @Test
    fun pointWithoutBuilding() {
        // 장소 글자가 다른 건물을 가리켜도 지도에서 고른 점으로 간다
        val d = NextClass.destination(entry("E8-1 앞 벤치", null, 36.6291, 127.4552, manual = true), buildings, "지정 위치")!!
        assertNull(d.building)
        assertEquals("E8-1 앞 벤치", d.name)
        assertEquals(36.6291, d.lat, 0.0)
        assertEquals(127.4552, d.lon, 0.0)
        assertEquals("지정 위치", NextClass.destination(entry("", null, 36.6291, 127.4552, manual = true), buildings, "지정 위치")!!.name)
    }

    @Test
    fun placeTextElseNothing() {
        assertEquals(e81, NextClass.destination(entry("E8-1-101"), buildings, "지정 위치")!!.building)
        assertNull(NextClass.destination(entry("온라인"), buildings, "지정 위치"))
    }
}
