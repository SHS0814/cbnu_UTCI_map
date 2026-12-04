package kr.ac.cbnu.campusshade.timetable

import java.time.LocalDate
import java.util.Locale

enum class EntryKind { CLASS, EVENT }

/** Where an entry came from: re-importing replaces [IMPORTED] ones and keeps [MANUAL] ones. */
enum class EntrySource { IMPORTED, MANUAL }

/**
 * One block in the timetable. It repeats every week on [dayOfWeek] (1 = Monday …
 * 7 = Sunday, as java.time) or happens once on [date]; exactly one of the two is set.
 * [startMinute] and [endMinute] are minutes since midnight. [buildingCode] is the
 * building's number such as "N13" (or its name when it has none); [buildingManual]
 * is true when the user picked it, so a re-import keeps it. [lat] and [lon] are a
 * point picked on the map ('지도에서 고르기'): the building's own point, or a spot
 * with no building (then [buildingCode] is null); both or neither are set.
 */
data class Entry(
    val id: String,
    val title: String,
    val kind: EntryKind,
    val dayOfWeek: Int?,
    val date: LocalDate?,
    val startMinute: Int,
    val endMinute: Int,
    val place: String = "",
    val buildingCode: String? = null,
    val source: EntrySource = EntrySource.MANUAL,
    val note: String? = null,
    val buildingManual: Boolean = false,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    /** The weekday it falls on: [dayOfWeek], or [date]'s. */
    val weekday: Int get() = dayOfWeek ?: date?.dayOfWeek?.value ?: 1

    fun occursOn(day: LocalDate): Boolean =
        if (date != null) date == day else dayOfWeek == day.dayOfWeek.value
}

object TimeText {
    /** 600 → "10:00". */
    fun hm(minute: Int): String = String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60)

    private val DAY_NAMES = listOf("월", "화", "수", "목", "금", "토", "일")

    /** 1 → "월" … 7 → "일". */
    fun dayName(dayOfWeek: Int): String = DAY_NAMES[(dayOfWeek - 1).coerceIn(0, 6)]
}
