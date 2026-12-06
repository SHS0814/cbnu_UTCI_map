package kr.ac.cbnu.campusshade.timetable

import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.BuildingSearch

/**
 * Which of our buildings a class's place text is in. Pure Kotlin so it can be
 * unit tested. Handles
 *  - a building number first: "E8-1-442(44-442)" (Everytime's CBNU form),
 *    "N13-201", "N13 201", "E8-7(전자정보3관) 101", "S1-6-101";
 *  - otherwise a name or a common short name: "경영대학 201호", "학연산 312".
 * Unknown or ambiguous text gives null, and the user picks the building.
 */
object RoomMatcher {
    // 건물 번호 뒤에 붙은 -숫자: 1~2자리는 동 번호(E8-7, S1-6), 3자리 이상은 호실로 본다.
    private val CODE = Regex("""(?<![A-Za-z0-9])([NSEHnseh])\s*-?\s*(\d{1,2})((?:-\d+)*)""")
    // 따로 떨어진 호실 번호만 지운다 ("전자정보3관"의 3은 이름의 일부).
    private val ROOM = Regex("""(?<![\p{L}\d])\d+(?:-\d+)*\s*(?:호실|호)?""")
    private val BRACKETS = Regex("""[()\[\]]""")

    /**
     * Short names students use → building number. Only unambiguous ones; the
     * full names come from the buildings list itself.
     */
    private val ALIASES: Map<String, String> = mapOf(
        "학연산" to "E10", // 학연산공동교육관 (강의실) — 학연산공동기술연구원(E9)은 연구동
        "경영대" to "N13",
        "사회대" to "N15",
        "인문대" to "N16-1",
        "법학관" to "N18",
        "중도" to "N12",
        "중앙도서관" to "N12",
        "합강" to "E8-2",
        "합동강의실" to "E8-2",
        "전자정보3관" to "S4-1",
        "전정3관" to "S4-1",
        "자연대1호관" to "S1-1",
        "자연대본관" to "S1-1",
        "사범대강의동" to "E1-2",
        "사범대실험동" to "E1-1",
        "수의대" to "E12-1",
        "공학지원센터" to "E8-8",
        "제5공학관" to "E8-10",
        "개신문화관" to "E2",
        "신학생회관" to "E3",
        "구학생회관" to "S14",
    )

    fun match(place: String, buildings: List<Building>): Building? {
        val text = place.trim()
        if (text.isEmpty() || buildings.isEmpty()) return null
        byNumber(text, buildings)?.let { return it }
        return byName(text, buildings)
    }

    /** The building whose number or (for one without a number) name is [code]. */
    fun find(code: String?, buildings: List<Building>): Building? {
        if (code.isNullOrBlank()) return null
        val key = BuildingSearch.normalize(code)
        return buildings.firstOrNull { it.number?.let(BuildingSearch::normalize) == key }
            ?: buildings.firstOrNull { it.number == null && BuildingSearch.normalize(it.name) == key }
    }

    /** What to store for [building]: its number, or its name when it has none. */
    fun codeOf(building: Building): String = building.number ?: building.name

    private fun byNumber(text: String, buildings: List<Building>): Building? {
        for (m in CODE.findAll(text)) {
            val base = m.groupValues[1].uppercase() + m.groupValues[2]
            // 짧은 동 번호(1~2자리)만 이어 붙여 본다: E8-7-101 → E8-7, 101은 호실
            val parts = m.groupValues[3].split('-').filter { it.isNotEmpty() }.takeWhile { it.length <= 2 }
            val candidates = (parts.size downTo 0).map { n -> (listOf(base) + parts.take(n)).joinToString("-") }
            for (candidate in candidates) {
                find(candidate, buildings)?.let { return it }
            }
        }
        return null
    }

    private fun byName(text: String, buildings: List<Building>): Building? {
        // 괄호 안 이름도 따로 본다: "공대공학관(E8-7)" 같은 꼴은 이미 번호로 찾았다.
        val pieces = listOf(text) + Regex("""\(([^)]*)\)""").findAll(text).map { it.groupValues[1] }
        for (piece in pieces) {
            val key = BuildingSearch.normalize(ROOM.replace(BRACKETS.replace(piece, " "), " ")).trimEnd('-')
            if (key.isEmpty()) continue
            ALIASES.entries.firstOrNull { (alias, _) -> key == alias || key.startsWith(alias) && alias.length >= 3 }
                ?.let { (_, code) -> find(code, buildings)?.let { return it } }
            val names = buildings.map { it to BuildingSearch.normalize(it.name) }
            names.firstOrNull { it.second == key }?.let { return it.first }
            val starting = names.filter { it.second.startsWith(key) || key.startsWith(it.second) }
            if (starting.size == 1) return starting.single().first
        }
        return null
    }
}
