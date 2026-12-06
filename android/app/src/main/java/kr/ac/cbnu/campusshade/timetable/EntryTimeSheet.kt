package kr.ac.cbnu.campusshade.timetable

import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.SheetEntryTimeBinding
import kr.ac.cbnu.campusshade.ui.SkySlider
import kr.ac.cbnu.campusshade.ui.SkyTrackDrawable
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The 시작 / 끝 picker of [EntryEditor], in the map's time-sheet design: the campus
 * sky dome on [date] at the chosen time, sunrise/sunset, the big time and the
 * sky-coloured 0–24 h slider (5-minute steps). [onPicked] only runs on '확인';
 * dismissing the sheet keeps the old time.
 */
class EntryTimeSheet(
    private val activity: AppCompatActivity,
    private val title: Int,
    private val date: LocalDate,
    private val initial: Int,
    private val onPicked: (Int) -> Unit,
) {
    fun show() {
        val sheet = SheetEntryTimeBinding.inflate(activity.layoutInflater)
        val dialog = BottomSheetDialog(activity).apply { setContentView(sheet.root) }
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        val density = activity.resources.displayMetrics.density
        val track = SkyTrackDrawable(density).apply { setDate(date) }
        val thumb = SkySlider.thumb(density)
        sheet.entryTimeTitle.setText(title)
        sheet.sunTimes.text = SkySlider.sunTimes(activity, date)
        sheet.dateText.text = date.format(DATE_LABEL)
        sheet.timeSlider.progressDrawable = track
        sheet.timeSlider.thumb = thumb
        sheet.timeSlider.elevation = 0f

        var minutes = initial.coerceIn(0, 24 * 60 - 1)
        fun showTime(userDriven: Boolean) {
            sheet.selectedTime.text = activity.getString(R.string.clock_time, minutes / 60, minutes % 60)
            sheet.skyDome.setMoment(date, minutes, userDriven = userDriven)
            SkySlider.showSun(activity, thumb, sheet.skyDome, date, minutes)
        }
        sheet.timeSlider.progress = minutes / STEP
        showTime(userDriven = false)
        sheet.timeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                minutes = progress * STEP
                showTime(userDriven = true)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        sheet.entryTimeNow.setOnClickListener {
            minutes = nowRounded(LocalTime.now())
            sheet.timeSlider.progress = minutes / STEP
            showTime(userDriven = false)
        }
        sheet.entryTimeConfirm.setOnClickListener {
            onPicked(minutes)
            dialog.dismiss()
        }
        dialog.show()
    }

    companion object {
        const val STEP = 5
        private val DATE_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)

        /** Now to the nearest 5 minutes, at most 23:55 (the slider's end). */
        fun nowRounded(now: LocalTime): Int =
            ((now.hour * 60 + now.minute + STEP / 2) / STEP * STEP).coerceAtMost(24 * 60 - STEP)

        /** The day whose sky the picker shows: the one-off date, or the next [weekday] (1 = 월) from [today]. */
        fun skyDate(onceDate: LocalDate?, weekday: Int, today: LocalDate): LocalDate =
            onceDate ?: today.plusDays(((weekday - today.dayOfWeek.value + 7) % 7).toLong())
    }
}
