package kr.ac.cbnu.campusshade.timetable

import android.content.Context
import java.io.File
import java.util.UUID

/**
 * The timetable, kept only on this phone (files/timetable.json). Nothing here
 * is ever sent to our server.
 */
class TimetableStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, FILE_NAME)

    fun load(): List<Entry> =
        if (file.exists()) TimetableJson.read(runCatching { file.readText() }.getOrDefault("")) else emptyList()

    fun save(entries: List<Entry>) {
        // 다 쓴 뒤에 바꿔 끼워, 쓰다가 앱이 꺼져도 예전 파일이 남게 한다.
        val temp = File(file.parentFile, "$FILE_NAME.tmp")
        temp.writeText(TimetableJson.write(entries))
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    fun upsert(entry: Entry) = upsertAll(listOf(entry))

    fun upsertAll(entries: List<Entry>) {
        val ids = entries.map { it.id }.toSet()
        save(load().filterNot { it.id in ids } + entries)
    }

    fun delete(id: String) = save(load().filterNot { it.id == id })

    companion object {
        private const val FILE_NAME = "timetable.json"
        fun newId(): String = UUID.randomUUID().toString()
    }
}
