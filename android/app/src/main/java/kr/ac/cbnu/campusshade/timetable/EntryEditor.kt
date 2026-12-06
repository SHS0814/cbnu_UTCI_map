package kr.ac.cbnu.campusshade.timetable

import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDialog
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.BuildingAdapter
import kr.ac.cbnu.campusshade.BuildingSearch
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.DialogBuildingPickerBinding
import kr.ac.cbnu.campusshade.databinding.DialogTimetableEntryBinding
import org.maplibre.android.geometry.LatLng
import java.time.LocalDate

/**
 * The add / edit dialog for one timetable entry. [onSave] gets the edited entry,
 * one per picked weekday for a weekly entry ([EntryDays.expand]), and [onDelete]
 * the id to delete. Places that match no building get '건물 선택',
 * which opens the same building search the map uses, or '지도에서 고르기'
 * ([PlacePicker]) for a building or any spot on the map.
 */
class EntryEditor(
    private val activity: AppCompatActivity,
    private val buildings: () -> List<Building>,
    private val onSave: (List<Entry>) -> Unit,
    private val onDelete: (String) -> Unit,
) {
    fun show(existing: Entry?, defaultDay: Int = LocalDate.now().dayOfWeek.value) {
        val b = DialogTimetableEntryBinding.inflate(activity.layoutInflater)
        var start = existing?.startMinute ?: 9 * 60
        var end = existing?.endMinute ?: (10 * 60 + 15)
        var date: LocalDate = existing?.date ?: LocalDate.now()
        // 저장된 건물이 없으면 장소로 다시 맞춰 본다 (가져올 때 건물 목록이 없었을 수 있다).
        // 손으로 고른 곳(지도에서 고른 건물 밖의 점 포함)은 그대로 둔다.
        var buildingCode = existing?.buildingCode
            ?: existing?.takeUnless { it.buildingManual }?.place?.let { RoomMatcher.match(it, buildings()) }?.let(RoomMatcher::codeOf)
        var buildingManual = existing?.buildingManual ?: false
        // 지도에서 고른 곳: 건물이면 그 건물 위치, 건물이 아니면 그 점 (buildingCode 없음)
        var lat = existing?.lat
        var lon = existing?.lon

        b.entryTitle.setText(existing?.title.orEmpty())
        b.entryPlace.setText(existing?.place.orEmpty())
        b.entryNote.setText(existing?.note.orEmpty())
        b.entryImportedNote.visibility = if (existing?.source == EntrySource.IMPORTED) View.VISIBLE else View.GONE
        b.entryHeaderTitle.setText(if (existing == null) R.string.entry_new else R.string.entry_edit)
        b.entryDelete.visibility = if (existing != null) View.VISIBLE else View.GONE

        // 요일 동그라미: 여러 개 고를 수 있고, 마지막 하나는 끌 수 없다 (selected = 고름).
        val dayButtons = listOf(b.entryDay1, b.entryDay2, b.entryDay3, b.entryDay4, b.entryDay5, b.entryDay6, b.entryDay7)
        fun markDay(view: TextView, on: Boolean) {
            view.isSelected = on
            view.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
        }
        dayButtons.forEach { markDay(it, false) }
        markDay(dayButtons[(existing?.dayOfWeek ?: defaultDay) - 1], true)
        dayButtons.forEach { day ->
            day.setOnClickListener {
                if (day.isSelected && dayButtons.count { it.isSelected } == 1) return@setOnClickListener
                markDay(day, !day.isSelected)
            }
        }

        // 매주 / 하루만 칸: 고른 쪽이 흰 알약, 굵은 글씨.
        var once = existing?.date != null
        fun showRepeat() {
            listOf(b.entryWeekly to !once, b.entryOnce to once).forEach { (view, on) ->
                view.isSelected = on
                view.setTypeface(null, if (on) Typeface.BOLD else Typeface.NORMAL)
            }
            b.entryDays.visibility = if (once) View.GONE else View.VISIBLE
            b.entryDate.visibility = if (once) View.VISIBLE else View.GONE
        }
        showRepeat()
        b.entryWeekly.setOnClickListener { once = false; showRepeat() }
        b.entryOnce.setOnClickListener { once = true; showRepeat() }

        fun showDate() { b.entryDateText.text = "${date.monthValue}월 ${date.dayOfMonth}일 (${TimeText.dayName(date.dayOfWeek.value)})" }
        fun showTimes() {
            b.entryStartTime.text = TimeText.hm(start)
            b.entryEndTime.text = TimeText.hm(end)
            b.entryStart.contentDescription = "${activity.getString(R.string.entry_start)} ${TimeText.hm(start)}"
            b.entryEnd.contentDescription = "${activity.getString(R.string.entry_end)} ${TimeText.hm(end)}"
        }
        fun showBuilding() {
            val building = RoomMatcher.find(buildingCode, buildings())
            val chosen = building?.label ?: buildingCode
                ?: if (lat != null && lon != null) activity.getString(R.string.entry_map_point) else null
            b.entryBuilding.text = chosen ?: activity.getString(R.string.entry_pick_building)
            b.entryBuilding.setTextColor(ContextCompat.getColor(activity, if (chosen != null) R.color.text_primary else R.color.text_hint))
        }
        showDate(); showTimes(); showBuilding()

        b.entryDate.setOnClickListener {
            DatePickerDialog(activity, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); showDate() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        // 시작·끝: 지도 시각 시트와 같은 하늘 돔 + 슬라이더 (그 일정 날의 하늘)
        fun skyDate() = EntryTimeSheet.skyDate(
            if (once) date else null,
            dayButtons.indexOfFirst { it.isSelected }.takeIf { it >= 0 }?.plus(1) ?: defaultDay,
            LocalDate.now(),
        )
        b.entryStart.setOnClickListener {
            EntryTimeSheet(activity, R.string.entry_start_sheet, skyDate(), start) { picked ->
                val length = end - start
                start = picked
                end = (start + length.coerceAtLeast(5)).coerceAtMost(24 * 60 - 1)
                showTimes()
            }.show()
        }
        b.entryEnd.setOnClickListener {
            EntryTimeSheet(activity, R.string.entry_end_sheet, skyDate(), end) { picked -> end = picked; showTimes() }.show()
        }
        // 장소를 고치면, 손으로 고른 건물이 없을 때만 다시 맞춰 본다.
        b.entryPlace.doAfterTextChanged { text ->
            if (buildingManual) return@doAfterTextChanged
            buildingCode = RoomMatcher.match(text.toString(), buildings())?.let(RoomMatcher::codeOf)
            showBuilding()
        }
        b.entryBuilding.setOnClickListener {
            pickBuilding { picked ->
                buildingCode = picked?.let(RoomMatcher::codeOf)
                buildingManual = picked != null
                lat = null; lon = null
                showBuilding()
            }
        }
        b.entryBuildingMap.setOnClickListener {
            val here = RoomMatcher.find(buildingCode, buildings())?.let { LatLng(it.latitude, it.longitude) }
                ?: if (lat != null && lon != null) LatLng(lat!!, lon!!) else null
            PlacePicker(activity, here) { picked, point ->
                buildingCode = picked?.let(RoomMatcher::codeOf)
                buildingManual = true
                lat = picked?.latitude ?: point.latitude
                lon = picked?.longitude ?: point.longitude
                showBuilding()
            }.show()
        }

        // 가운데 뜨는 둥근 창 (바닥 시트 아님): 화면 폭의 대부분, 길면 가운데만 스크롤.
        val dialog = AppCompatDialog(activity)
        dialog.supportRequestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(b.root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            val metrics = activity.resources.displayMetrics
            val margin = (16 * metrics.density).toInt()
            setLayout((metrics.widthPixels - 2 * margin).coerceAtMost((480 * metrics.density).toInt()), WindowManager.LayoutParams.WRAP_CONTENT)
        }
        b.entryClose.setOnClickListener { dialog.dismiss() }
        if (existing != null) {
            b.entryDelete.setOnClickListener { confirmDelete(existing) { dialog.dismiss() } }
        }
        b.entrySave.setOnClickListener {
            val title = b.entryTitle.text.toString().trim()
            if (title.isEmpty()) { toast(R.string.entry_need_title); return@setOnClickListener }
            if (end <= start) { toast(R.string.entry_need_time); return@setOnClickListener }
            val days = dayButtons.filter { it.isSelected }.map { dayButtons.indexOf(it) + 1 }
                .ifEmpty { listOf(defaultDay) }
            val edited = Entry(
                id = existing?.id ?: TimetableStore.newId(),
                title = title,
                kind = existing?.kind ?: EntryKind.EVENT,
                dayOfWeek = if (once) null else days.first(),
                date = if (once) date else null,
                startMinute = start,
                endMinute = end,
                place = b.entryPlace.text.toString().trim(),
                buildingCode = buildingCode,
                source = existing?.source ?: EntrySource.MANUAL,
                note = b.entryNote.text.toString().trim().ifEmpty { null },
                buildingManual = buildingManual,
                lat = lat?.takeIf { lon != null },
                lon = lon?.takeIf { lat != null },
            )
            onSave(if (once) listOf(edited) else EntryDays.expand(edited, days, existing?.dayOfWeek, TimetableStore::newId))
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun confirmDelete(entry: Entry, onDeleted: () -> Unit) {
        AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.entry_delete_confirm, entry.title))
            .setPositiveButton(R.string.entry_delete) { _, _ -> onDelete(entry.id); onDeleted() }
            .setNegativeButton(R.string.entry_cancel, null)
            .show()
    }

    /** The map's building search in a dialog; null for '건물 없음'. */
    private fun pickBuilding(onPicked: (Building?) -> Unit) {
        val b = DialogBuildingPickerBinding.inflate(activity.layoutInflater)
        val adapter = BuildingAdapter(activity.layoutInflater)
        b.pickerList.adapter = adapter
        fun refresh() {
            val all = buildings()
            adapter.items = BuildingSearch.search(all, b.pickerQuery.text.toString())
            b.pickerEmpty.setText(if (all.isEmpty()) R.string.buildings_loading else R.string.search_empty)
            b.pickerEmpty.visibility = if (adapter.items.isEmpty()) View.VISIBLE else View.GONE
        }
        b.pickerQuery.doAfterTextChanged { refresh() }
        refresh()
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.building_picker_title)
            .setView(b.root)
            .setNeutralButton(R.string.building_picker_none) { _, _ -> onPicked(null) }
            .setNegativeButton(R.string.entry_cancel, null)
            .create()
        b.pickerList.setOnItemClickListener { _, _, position, _ ->
            onPicked(adapter.getItem(position))
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun toast(text: Int) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
}
