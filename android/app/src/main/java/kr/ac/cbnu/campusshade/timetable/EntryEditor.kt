package kr.ac.cbnu.campusshade.timetable

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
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
        // 수업/일정 구분은 없앴다: 직접 넣는 것은 모두 '일정'.
        b.entryKindGroup.visibility = View.GONE

        (1..7).forEach { day ->
            val chip = activity.layoutInflater.inflate(R.layout.item_zone_chip, b.entryDays, false) as Chip
            chip.id = View.generateViewId()
            chip.text = TimeText.dayName(day)
            chip.tag = day
            b.entryDays.addView(chip)
            if (day == (existing?.dayOfWeek ?: defaultDay)) b.entryDays.check(chip.id)
        }
        // 월~일 일곱 개가 한 줄에 같은 폭으로 들어가게
        b.entryDays.post {
            val gap = b.entryDays.chipSpacingHorizontal
            val each = (b.entryDays.width - b.entryDays.paddingLeft - b.entryDays.paddingRight - gap * 6) / 7
            if (each <= 0) return@post
            for (i in 0 until b.entryDays.childCount) {
                val chip = b.entryDays.getChildAt(i) as Chip
                chip.layoutParams = chip.layoutParams.apply { width = each }
                chip.minWidth = 0
                chip.chipMinHeight = 36 * activity.resources.displayMetrics.density
                chip.chipStartPadding = 0f; chip.chipEndPadding = 0f
                chip.textStartPadding = 0f; chip.textEndPadding = 0f
                chip.textAlignment = View.TEXT_ALIGNMENT_CENTER
            }
            b.entryDays.requestLayout()
        }

        fun showRepeat(once: Boolean) {
            b.entryDays.visibility = if (once) View.GONE else View.VISIBLE
            b.entryDate.visibility = if (once) View.VISIBLE else View.GONE
        }
        b.entryRepeatGroup.check(if (existing?.date != null) R.id.entryOnce else R.id.entryWeekly)
        showRepeat(existing?.date != null)
        b.entryRepeatGroup.addOnButtonCheckedListener { _, id, checked -> if (checked) showRepeat(id == R.id.entryOnce) }

        fun showDate() { b.entryDate.text = "${date.monthValue}월 ${date.dayOfMonth}일 (${TimeText.dayName(date.dayOfWeek.value)})" }
        fun showTimes() {
            b.entryStart.text = "${activity.getString(R.string.entry_start)} ${TimeText.hm(start)}"
            b.entryEnd.text = "${activity.getString(R.string.entry_end)} ${TimeText.hm(end)}"
        }
        fun showBuilding() {
            val building = RoomMatcher.find(buildingCode, buildings())
            b.entryBuilding.text = building?.label ?: buildingCode
                ?: activity.getString(if (lat != null && lon != null) R.string.entry_map_point else R.string.entry_pick_building)
        }
        showDate(); showTimes(); showBuilding()

        b.entryDate.setOnClickListener {
            DatePickerDialog(activity, { _, y, m, d -> date = LocalDate.of(y, m + 1, d); showDate() }, date.year, date.monthValue - 1, date.dayOfMonth).show()
        }
        b.entryStart.setOnClickListener {
            TimePickerDialog(activity, { _, h, m ->
                val length = end - start
                start = h * 60 + m
                end = (start + length.coerceAtLeast(5)).coerceAtMost(24 * 60 - 1)
                showTimes()
            }, start / 60, start % 60, true).show()
        }
        b.entryEnd.setOnClickListener {
            TimePickerDialog(activity, { _, h, m -> end = h * 60 + m; showTimes() }, end / 60, end % 60, true).show()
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

        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing == null) R.string.entry_new else R.string.entry_edit)
            .setView(b.root)
            .setPositiveButton(R.string.entry_save, null)
            .setNegativeButton(R.string.entry_cancel, null)
        if (existing != null) {
            builder.setNeutralButton(R.string.entry_delete) { _, _ -> confirmDelete(existing) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = b.entryTitle.text.toString().trim()
                if (title.isEmpty()) { toast(R.string.entry_need_title); return@setOnClickListener }
                if (end <= start) { toast(R.string.entry_need_time); return@setOnClickListener }
                val once = b.entryRepeatGroup.checkedButtonId == R.id.entryOnce
                val days = b.entryDays.checkedChipIds.mapNotNull { b.entryDays.findViewById<Chip>(it)?.tag as? Int }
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
        }
        dialog.show()
    }

    private fun confirmDelete(entry: Entry) {
        AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.entry_delete_confirm, entry.title))
            .setPositiveButton(R.string.entry_delete) { _, _ -> onDelete(entry.id) }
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
