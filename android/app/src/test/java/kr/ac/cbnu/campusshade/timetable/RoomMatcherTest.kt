package kr.ac.cbnu.campusshade.timetable

import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.BuildingSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoomMatcherTest {
    // A few names as /api/buildings has them.
    private val buildings = listOf(
        "경영대학 본관 (N13)", "공학관 (E8-1)", "합동강의실 (E8-2)", "공대공학관 (E8-7)", "전자정보 3관 (S4-1)",
        "학연산공동교육관 (E10)", "학연산공동기술연구원 (E9)", "자연대 6호관 (S1-6)", "자연과학대학 본관 (S1-1)",
        "사범대학 실험동 (E1-1)", "사범대학 강의동 (E1-2)", "중앙도서관 신관 (N12)", "진리관",
    ).map { BuildingSearch.parse(it, 0.0, 0.0)!! }

    private fun code(place: String): String? = RoomMatcher.match(place, buildings)?.let(RoomMatcher::codeOf)

    @Test
    fun buildingNumbers() {
        assertEquals("N13", code("N13-201"))
        assertEquals("N13", code("N13 201"))
        assertEquals("N13", code("n13-201호"))
        assertEquals("E8-7", code("E8-7(전자정보3관) 101"))
        assertEquals("S1-6", code("S1-6-101"))
        assertEquals("E10", code("E10-312"))
    }

    @Test
    fun everytimeCbnuForm() {
        // 에브리타임의 충북대 표기: 건물번호-호실(내부코드-호실)
        assertEquals("E8-1", code("E8-1-442(44-442)"))
        assertEquals("E8-7", code("E8-7-340(50-340)"))
        assertEquals("E1-1", code("E1-1-148"))
    }

    @Test
    fun namesAndShortNames() {
        assertEquals("N13", code("경영대학 201호"))
        assertEquals("E10", code("학연산 312"))
        assertEquals("S4-1", code("전자정보3관 101"))
        assertEquals("E8-2", code("합동강의실 105호"))
        assertEquals("진리관", code("진리관 101"))
    }

    @Test
    fun unknownOrAmbiguous() {
        assertNull(code(""))
        assertNull(code("온라인"))
        assertNull(code("X1-101"))
        // 사범대학 강의동·실험동 둘 다 맞으면 고르지 않는다
        assertNull(code("사범대학 101"))
        assertNull(RoomMatcher.match("N13-201", emptyList<Building>()))
    }

    @Test
    fun findByStoredCode() {
        assertEquals("경영대학 본관", RoomMatcher.find("N13", buildings)?.name)
        assertEquals("진리관", RoomMatcher.find("진리관", buildings)?.name)
        assertNull(RoomMatcher.find(null, buildings))
    }
}
