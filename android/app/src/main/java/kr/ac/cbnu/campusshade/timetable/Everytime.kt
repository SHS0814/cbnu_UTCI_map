package kr.ac.cbnu.campusshade.timetable

import org.w3c.dom.Element
import java.io.StringReader
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Reading an Everytime (에브리타임) public timetable share. Pure Kotlin so it can
 * be unit tested; the request itself is in [EverytimeClient].
 *
 * Format, checked against a real share (Dec 2026):
 *  <response>
 *    <table year=".." semester=".." status="1" identifier="..">
 *      <subject id="..">
 *        <name value="과목명"/> <professor value="교수"/>
 *        <time value="월 10,11,12 [E8-1-442]">
 *          <data day="0" starttime="120" endtime="156" place="E8-1-442(44-442)"/>
 *        </time>
 *        <place value=".."/> <credit value=".."/> <closed value="0"/> <internal value=".."/>
 *      </subject> …
 *    </table>
 *    <user name=".."/> <primaryTables>…</primaryTables>
 *  </response>
 * day 0 = Monday … 6 = Sunday; starttime/endtime count 5-minute steps from
 * midnight (120 = 10:00). A private or unknown link answers <response>-1</response>.
 * Only subjects are read; <user> and the rest are ignored and never stored.
 */
object Everytime {
    private val IDENTIFIER = Regex("""^[A-Za-z0-9_-]{4,64}$""")

    /**
     * The share identifier in what the user pasted: "https://everytime.kr/@AbCd123",
     * "everytime.kr/@AbCd123/", "…/@AbCd123?x=1", "m.everytime.kr/@AbCd123", or
     * "@AbCd123" alone. Null for anything else.
     */
    fun identifier(link: String): String? {
        var text = link.trim()
        if (text.isEmpty()) return null
        text = text.replace(Regex("""^[A-Za-z][A-Za-z0-9+.-]*://"""), "")
        text = text.substringBefore('#').substringBefore('?').trimEnd('/')
        val path = if (text.startsWith("@")) {
            text
        } else {
            val slash = text.indexOf('/')
            if (slash < 0) return null
            val host = text.substring(0, slash).lowercase().substringBefore(':')
            if (host != "everytime.kr" && !host.endsWith(".everytime.kr")) return null
            text.substring(slash + 1)
        }
        if (!path.startsWith("@") || path.contains('/')) return null
        return path.drop(1).takeIf { IDENTIFIER.matches(it) }
    }

    /** Everytime's 5-minute steps since midnight → minutes since midnight: 108 → 540 (09:00). */
    fun unitsToMinutes(units: Int): Int = units * 5

    /** Everytime's day (0 = Monday) → java.time's (1 = Monday). */
    fun dayOfWeek(day: Int): Int = day + 1

    /** One class meeting from the XML, before it becomes an [Entry]. */
    data class Meeting(
        val title: String,
        val professor: String,
        val dayOfWeek: Int,
        val startMinute: Int,
        val endMinute: Int,
        val place: String,
    )

    sealed class Result {
        data class Ok(val meetings: List<Meeting>) : Result()
        /** The link is private, wrong or deleted (<response>-1</response>). */
        object NotFound : Result()
        /** A table with no classes in it. */
        object Empty : Result()
        /** Not what we expect: Everytime may have changed its format. */
        data class BadFormat(val detail: String) : Result()
    }

    fun parse(xml: String): Result {
        val root = try {
            val factory = DocumentBuilderFactory.newInstance()
            // 외부 엔티티는 읽지 않는다.
            runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { factory.isExpandEntityReferences = false }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml))).documentElement
        } catch (e: Exception) {
            return Result.BadFormat("XML이 아니에요")
        }
        if (root.tagName != "response") return Result.BadFormat("응답 형식이 바뀌었어요")
        val table = root.children("table").firstOrNull()
        if (table == null) {
            // -1 (또는 다른 숫자 코드)만 오면 비공개·없는 링크
            return if (root.textContent.trim().matches(Regex("""-?\d+"""))) Result.NotFound
            else Result.BadFormat("시간표가 없어요")
        }
        val meetings = mutableListOf<Meeting>()
        for (subject in table.children("subject")) {
            val title = subject.value("name")?.trim().orEmpty()
            if (title.isEmpty()) return Result.BadFormat("과목 이름이 없어요")
            val professor = subject.value("professor")?.trim().orEmpty()
            val times = subject.children("time").flatMap { it.children("data") }
            for (data in times) {
                val day = data.getAttribute("day").toIntOrNull()
                val start = data.getAttribute("starttime").toIntOrNull()
                val end = data.getAttribute("endtime").toIntOrNull()
                if (day == null || start == null || end == null || day !in 0..6 ||
                    start !in 0..288 || end !in 0..288 || end <= start
                ) return Result.BadFormat("수업 시간을 읽을 수 없어요")
                meetings += Meeting(title, professor, dayOfWeek(day), unitsToMinutes(start), unitsToMinutes(end), data.getAttribute("place").trim())
            }
        }
        return if (meetings.isEmpty()) Result.Empty else Result.Ok(meetings)
    }

    /** [meetings] as imported timetable entries, each with a new id. */
    fun toEntries(
        meetings: List<Meeting>,
        matchBuilding: (String) -> String? = { null },
        newId: () -> String = { UUID.randomUUID().toString() },
    ): List<Entry> = meetings.map { m ->
        Entry(
            id = newId(),
            title = m.title,
            kind = EntryKind.CLASS,
            dayOfWeek = m.dayOfWeek,
            date = null,
            startMinute = m.startMinute,
            endMinute = m.endMinute,
            place = m.place,
            buildingCode = m.place.takeIf { it.isNotEmpty() }?.let(matchBuilding),
            source = EntrySource.IMPORTED,
            note = m.professor.takeIf { it.isNotEmpty() },
        )
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }.filter { it.tagName == tag }
    }

    private fun Element.value(tag: String): String? = children(tag).firstOrNull()?.getAttribute("value")
}
