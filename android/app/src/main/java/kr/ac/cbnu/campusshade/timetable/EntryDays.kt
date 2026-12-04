package kr.ac.cbnu.campusshade.timetable

/** Saving a weekly entry with several weekdays picked. Pure, so it can be unit tested. */
object EntryDays {
    /**
     * One weekly entry per day in [days] (1 = Monday … 7 = Sunday), copied from
     * [edited]. [edited]'s id stays on [originalDay] when that day is still picked,
     * else on the first picked day (so deselecting its own day moves it); the other
     * days get ids from [newId] and are the user's own ([EntrySource.MANUAL]), so a
     * re-import never removes them. [originalDay] is null for a new entry or one
     * that was on a date. Sorted by day; empty [days] gives just [edited].
     */
    fun expand(edited: Entry, days: Collection<Int>, originalDay: Int?, newId: () -> String): List<Entry> {
        val sorted = days.filter { it in 1..7 }.distinct().sorted()
        if (sorted.isEmpty()) return listOf(edited)
        val keepDay = originalDay?.takeIf { it in sorted } ?: sorted.first()
        return sorted.map { day ->
            if (day == keepDay) edited.copy(dayOfWeek = day, date = null)
            else edited.copy(id = newId(), dayOfWeek = day, date = null, source = EntrySource.MANUAL)
        }
    }
}
