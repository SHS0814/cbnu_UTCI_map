package kr.ac.cbnu.campusshade.timetable

import kr.ac.cbnu.campusshade.Building
import java.time.LocalDateTime
import kotlin.math.ceil

/** Which entry the main screen's card points at. Pure Kotlin so it can be unit tested. */
object NextClass {
    /** Look this far ahead for the next entry. */
    const val LOOKAHEAD_MINUTES = 3 * 60
    /** An entry counts as "in progress" (still worth walking to) this long after it starts. */
    const val IN_PROGRESS_MINUTES = 10
    /** Walking speed for the straight-line estimate, the same as RouteParse's fallback. */
    const val WALK_METERS_PER_MINUTE = 72.0

    data class Pick(val entry: Entry, val inProgress: Boolean)

    /**
     * Where the card's route goes: a campus [building], or a spot picked on the
     * map ([building] null) called [name].
     */
    data class Destination(val building: Building?, val name: String, val lat: Double, val lon: Double)

    /**
     * [entry]'s destination: its building, else its map-picked point (named by the
     * place text, or [pointName] when there is none), else the building its place
     * text names. Null when it has none of them.
     */
    fun destination(entry: Entry, buildings: List<Building>, pointName: String): Destination? {
        RoomMatcher.find(entry.buildingCode, buildings)?.let { return Destination(it, it.label, it.latitude, it.longitude) }
        if (entry.lat != null && entry.lon != null) {
            return Destination(null, entry.place.trim().ifEmpty { pointName }, entry.lat, entry.lon)
        }
        return RoomMatcher.match(entry.place, buildings)?.let { Destination(it, it.label, it.latitude, it.longitude) }
    }

    /**
     * Today's entry to go to at [now]: one that started at most [IN_PROGRESS_MINUTES]
     * ago, else the first that starts within [LOOKAHEAD_MINUTES]. Null if none.
     */
    fun pick(entries: List<Entry>, now: LocalDateTime): Pick? {
        val today = now.toLocalDate()
        val minute = now.hour * 60 + now.minute
        return entries
            .filter { it.occursOn(today) }
            .filter { it.startMinute - minute in -IN_PROGRESS_MINUTES..LOOKAHEAD_MINUTES }
            .minWithOrNull(compareBy<Entry> { it.startMinute }.thenBy { it.title })
            ?.let { Pick(it, it.startMinute <= minute) }
    }

    /** A rough walk for [meters] in a straight line, at least 1 minute. */
    fun estimateMinutes(meters: Double): Int = ceil(meters / WALK_METERS_PER_MINUTE).toInt().coerceAtLeast(1)

    /**
     * "다음 수업 10:30 경영대학 본관 (N13) · 걸어서 6분". [placeName] is the building
     * or the place text; [walkMinutes] from the route, else [estimatedMinutes] as "약 N분".
     */
    fun label(pick: Pick, placeName: String?, walkMinutes: Int?, estimatedMinutes: Int?): String {
        val what = when {
            pick.inProgress && pick.entry.kind == EntryKind.CLASS -> "수업 중"
            pick.inProgress -> "진행 중"
            pick.entry.kind == EntryKind.CLASS -> "다음 수업"
            else -> "다음 일정"
        }
        val parts = mutableListOf("$what ${TimeText.hm(pick.entry.startMinute)}")
        placeName?.takeIf { it.isNotBlank() }?.let { parts[0] = "${parts[0]} $it" }
        when {
            walkMinutes != null -> parts += "걸어서 ${walkMinutes}분"
            estimatedMinutes != null -> parts += "약 ${estimatedMinutes}분"
        }
        return parts.joinToString(" · ")
    }
}
