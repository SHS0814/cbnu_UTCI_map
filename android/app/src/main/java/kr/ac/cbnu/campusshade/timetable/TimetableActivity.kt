package kr.ac.cbnu.campusshade.timetable

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ActivityTimetableBinding
import kr.ac.cbnu.campusshade.databinding.DialogEverytimeImportBinding
import okhttp3.Call
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * The timetable: this week's grid, the one-off entries, adding and editing, and
 * importing from an Everytime share link. Everything stays on the phone
 * ([TimetableStore]).
 */
class TimetableActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTimetableBinding
    private lateinit var store: TimetableStore
    private lateinit var editor: EntryEditor
    private var importCall: Call? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTimetableBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // targetSdk 35는 시스템 바 아래까지 그리므로 내용을 안쪽으로 민다.
        ViewCompat.setOnApplyWindowInsetsListener(binding.timetableRoot) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        store = TimetableStore(this)
        editor = EntryEditor(
            this,
            buildings = { CampusBuildings.list },
            onSave = { store.upsert(it); refresh() },
            onDelete = { store.delete(it); refresh() },
        )
        binding.timetableBack.setOnClickListener { finish() }
        binding.timetableAdd.setOnClickListener { editor.show(null) }
        binding.timetableImport.setOnClickListener { showImport() }
        binding.timetableGrid.onEntryTap = { editor.show(it) }
        binding.timetableGrid.weekStart = LocalDate.now().with(DayOfWeek.MONDAY)
        CampusBuildings.load(this) { }
        refresh()
    }

    override fun onDestroy() {
        importCall?.cancel()
        super.onDestroy()
    }

    private fun refresh() {
        val entries = store.load()
        binding.timetableGrid.entries = entries
        binding.timetableEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        val dated = entries.filter { it.date != null }.sortedWith(compareBy({ it.date }, { it.startMinute }))
        binding.timetableDatedTitle.visibility = if (dated.isEmpty()) View.GONE else View.VISIBLE
        binding.timetableDatedList.removeAllViews()
        val pad = (12 * resources.displayMetrics.density).toInt()
        dated.forEach { entry ->
            val date = entry.date!!
            val row = TextView(this).apply {
                text = buildString {
                    append("${date.monthValue}/${date.dayOfMonth}(${TimeText.dayName(date.dayOfWeek.value)}) ")
                    append("${TimeText.hm(entry.startMinute)}–${TimeText.hm(entry.endMinute)}  ${entry.title}")
                    if (entry.place.isNotBlank()) append(" · ${entry.place}")
                }
                minHeight = (48 * resources.displayMetrics.density).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(pad, 0, pad, 0)
                setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { editor.show(entry) }
            }
            binding.timetableDatedList.addView(row)
        }
    }

    private fun showImport() {
        val b = DialogEverytimeImportBinding.inflate(layoutInflater)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.import_title)
            .setView(b.root)
            .setPositiveButton(R.string.import_run, null)
            .setNegativeButton(R.string.entry_cancel, null)
            .create()
        dialog.setOnDismissListener { importCall?.cancel() }
        dialog.setOnShowListener {
            val run = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            run.setOnClickListener {
                val id = Everytime.identifier(b.importLink.text.toString())
                if (id == null) {
                    b.importStatus.setText(R.string.import_bad_link)
                    b.importStatus.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                run.isEnabled = false
                b.importStatus.setText(R.string.import_running)
                b.importStatus.visibility = View.VISIBLE
                importCall = EverytimeClient(this).fetch(id) { result ->
                    run.isEnabled = true
                    val error = when (result) {
                        is Everytime.Result.Ok -> null
                        Everytime.Result.NotFound -> getString(R.string.import_not_found)
                        Everytime.Result.Empty -> getString(R.string.import_empty)
                        is Everytime.Result.BadFormat -> result.detail
                    }
                    if (error != null) {
                        b.importStatus.text = getString(R.string.import_failed, error)
                        return@fetch
                    }
                    // 건물 목록이 아직 없으면 받은 뒤에 맞춘다 (못 받아도 카드·수정 화면에서 다시 맞춘다).
                    CampusBuildings.load(this) { buildings ->
                        importMeetings((result as Everytime.Result.Ok).meetings, buildings)
                        dialog.dismiss()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun importMeetings(meetings: List<Everytime.Meeting>, buildings: List<kr.ac.cbnu.campusshade.Building>) {
        val imported = Everytime.toEntries(meetings, matchBuilding = { place ->
            RoomMatcher.match(place, buildings)?.let(RoomMatcher::codeOf)
        })
        val merged = TimetableMerge.reimport(store.load(), imported)
        store.save(merged)
        refresh()
        val classes = merged.filter { it.source == EntrySource.IMPORTED }
        Toast.makeText(this, getString(R.string.import_done, classes.size, classes.count { it.buildingCode != null }), Toast.LENGTH_LONG).show()
    }

    companion object {
        fun open(context: Context) = context.startActivity(Intent(context, TimetableActivity::class.java))
    }
}
