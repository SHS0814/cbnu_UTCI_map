package kr.ac.cbnu.campusshade.timetable

/** Re-importing a timetable. Pure, so it can be unit tested. */
object TimetableMerge {
    /**
     * [current] with every imported entry replaced by [imported]. Manual entries
     * stay. An imported entry that matches an old one by title, weekday and start
     * keeps the old id, and the old building and map point when the user picked them by hand.
     */
    fun reimport(current: List<Entry>, imported: List<Entry>): List<Entry> {
        val oldImported = current.filter { it.source == EntrySource.IMPORTED }.associateBy(::key)
        val manual = current.filter { it.source == EntrySource.MANUAL }
        val merged = imported.map { new ->
            val old = oldImported[key(new)] ?: return@map new.copy(source = EntrySource.IMPORTED)
            new.copy(
                id = old.id,
                source = EntrySource.IMPORTED,
                buildingCode = if (old.buildingManual) old.buildingCode else new.buildingCode,
                buildingManual = old.buildingManual,
                lat = if (old.buildingManual) old.lat else new.lat,
                lon = if (old.buildingManual) old.lon else new.lon,
            )
        }
        return manual + merged
    }

    private fun key(e: Entry) = Triple(e.title.trim(), e.weekday, e.startMinute)
}
