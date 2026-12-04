package kr.ac.cbnu.campusshade.timetable

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** The timetable file's format: {"version":1,"entries":[…]}. Pure, so it can be unit tested. */
object TimetableJson {
    private const val VERSION = 1

    fun write(entries: List<Entry>): String {
        val array = JSONArray()
        entries.forEach { e ->
            array.put(
                JSONObject()
                    .put("id", e.id)
                    .put("title", e.title)
                    .put("kind", e.kind.name)
                    .putOpt("day", e.dayOfWeek)
                    .putOpt("date", e.date?.toString())
                    .put("start", e.startMinute)
                    .put("end", e.endMinute)
                    .put("place", e.place)
                    .putOpt("building", e.buildingCode)
                    .put("source", e.source.name)
                    .putOpt("note", e.note)
                    .put("buildingManual", e.buildingManual)
                    .putOpt("lat", e.lat)
                    .putOpt("lon", e.lon)
            )
        }
        return JSONObject().put("version", VERSION).put("entries", array).toString()
    }

    /** The entries in [text]; broken entries are skipped, a broken file is empty. */
    fun read(text: String): List<Entry> {
        val array = runCatching { JSONObject(text).optJSONArray("entries") }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i -> runCatching { entry(array.getJSONObject(i)) }.getOrNull() }
    }

    private fun entry(o: JSONObject): Entry? {
        val day = if (o.has("day") && !o.isNull("day")) o.getInt("day") else null
        val date = o.optString("date").takeIf { it.isNotEmpty() && !o.isNull("date") }?.let(LocalDate::parse)
        if ((day == null) == (date == null)) return null
        // 예전 파일에는 lat·lon이 없다. 둘 다 있을 때만 쓴다.
        val lat = if (o.has("lat") && !o.isNull("lat")) o.getDouble("lat") else null
        val lon = if (o.has("lon") && !o.isNull("lon")) o.getDouble("lon") else null
        val point = if (lat != null && lon != null) lat to lon else null
        return Entry(
            id = o.getString("id"),
            title = o.getString("title"),
            kind = EntryKind.valueOf(o.optString("kind", EntryKind.CLASS.name)),
            dayOfWeek = day,
            date = date,
            startMinute = o.getInt("start"),
            endMinute = o.getInt("end"),
            place = o.optString("place"),
            buildingCode = o.optString("building").takeIf { it.isNotEmpty() && !o.isNull("building") },
            source = EntrySource.valueOf(o.optString("source", EntrySource.MANUAL.name)),
            note = o.optString("note").takeIf { it.isNotEmpty() && !o.isNull("note") },
            buildingManual = o.optBoolean("buildingManual", false),
            lat = point?.first,
            lon = point?.second,
        )
    }
}
