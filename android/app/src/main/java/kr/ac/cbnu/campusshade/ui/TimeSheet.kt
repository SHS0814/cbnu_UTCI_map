package kr.ac.cbnu.campusshade.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.SunMoon
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.SheetTimeBinding
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The time card at the bottom right and the bottom sheet it opens: the
 * campus sky at the chosen moment, a 0–24 h slider coloured by that day's sky,
 * the date (tap to change it) and "현재 시각". The sheet is made once and reopened.
 */
class TimeSheet(private val activity: AppCompatActivity, private val binding: ActivityMainBinding) {
    private val sheet = SheetTimeBinding.inflate(activity.layoutInflater)
    private val dialog = BottomSheetDialog(activity).apply { setContentView(sheet.root) }

    /** Slider moved to [progress] (minutes after its start); [fromUser] false when set in code. */
    var onSlide: (progress: Int, fromUser: Boolean) -> Unit = { _, _ -> }
    var onNow: () -> Unit = {}
    var onPickDate: () -> Unit = {}

    private val density = activity.resources.displayMetrics.density
    private val track = SkyTrackDrawable(density)
    private val thumb = SkySlider.thumb(density)
    private var skyDate: LocalDate? = null
    private var skyMinutes = 0
    private var shownSky: Pair<LocalDate, Int>? = null
    // 손가락이 슬라이더 위에 있는 동안 (그동안은 돔이 애니메이션 없이 바로 따라간다)
    private var tracking = false
    private var userSliding = false

    init {
        sheet.timeSlider.progressDrawable = track
        sheet.timeSlider.thumb = thumb
        sheet.timeSlider.elevation = 0f
        sheet.timeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                userSliding = fromUser || tracking
                try {
                    onSlide(progress, fromUser)
                } finally {
                    userSliding = false
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) { tracking = true }
            override fun onStopTrackingTouch(seekBar: SeekBar?) { tracking = false }
        })
        sheet.nowButton.setOnClickListener { onNow() }
        sheet.dateText.setOnClickListener { onPickDate() }
        binding.timeCard.setOnClickListener { dialog.show() }
    }

    fun setProgress(progress: Int) {
        sheet.timeSlider.progress = progress
    }

    fun showSelectedTime(minutes: Int) {
        sheet.selectedTime.text = activity.getString(R.string.clock_time, minutes / 60, minutes % 60)
        skyMinutes = minutes
        skyDate?.let { showSky(it) }
    }

    // 돔·슬라이더 색·일출 일몰: 날짜가 바뀌면 그날의 해 경로부터 다시
    private fun showSky(date: LocalDate) {
        val newDate = date != skyDate
        skyDate = date
        if (newDate) {
            track.setDate(date)
            sheet.sunTimes.text = SkySlider.sunTimes(activity, date)
        }
        sheet.skyDome.setMoment(date, skyMinutes, userDriven = userSliding)
        // 한 번 움직일 때 showSelectedTime·showCard가 연달아 부르므로 같은 순간은 한 번만
        if (shownSky == date to skyMinutes) return
        shownSky = date to skyMinutes
        SkySlider.showSun(activity, thumb, sheet.skyDome, date, skyMinutes)
    }

    // 오른쪽 아래 시각 카드: "현재 시각"/"선택 시각", 시:분, 오늘이 아니면 날짜도
    fun showCard(followingNow: Boolean, minutes: Int, date: LocalDate, today: LocalDate) {
        binding.timeCardLabel.setText(TimeCardLabel.label(followingNow))
        binding.timeCardTime.text = activity.getString(R.string.clock_time, minutes / 60, minutes % 60)
        binding.timeCardDate.visibility = if (date == today) View.GONE else View.VISIBLE
        binding.timeCardDate.text = date.format(MONTH_DAY)
        // 그 시각 해가 지평선 위면 해, 아래면 달 (위상은 생략)
        val sun = SunMoon.sun(date.atStartOfDay(SunMoon.SEOUL).plusMinutes(minutes.toLong()))
        binding.timeCardIcon.setImageResource(if (sun.altitude > 0) R.drawable.ic_weather_sun else R.drawable.ic_weather_moon)
        showSky(date)
    }

    /**
     * The date above the big time. [observedAt] still arrives here but the observation
     * note now lives in the current-weather sheet, so it is not shown.
     */
    @Suppress("UNUSED_PARAMETER")
    fun showDataDate(date: LocalDate, today: LocalDate, observedAt: LocalDateTime?) {
        showSky(date)
        val text = date.format(DATE_LABEL)
        sheet.dateText.text = activity.getString(
            if (date == today) R.string.date_label_today else R.string.date_label,
            text,
        )
    }

    fun dismiss() = dialog.dismiss()

    private companion object {
        val MONTH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd")
        val DATE_LABEL: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 (E)", Locale.KOREAN)
    }
}

/**
 * What the map's time sheet and the timetable's time picker share around
 * [SkyDomeView] and [SkyTrackDrawable]: the white-ring thumb, the sunrise/sunset
 * line and the thumb colour + dome description for one moment.
 */
object SkySlider {
    private val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun thumb(density: Float): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        val size = (24 * density).toInt()
        setSize(size, size)
        setStroke((3 * density).toInt(), Color.WHITE)
    }

    fun sunTimes(context: Context, date: LocalDate): String {
        val (rise, set) = SunMoon.sunriseSunset(date)
        return if (rise != null && set != null) {
            context.getString(R.string.sun_times, rise.format(HOUR_MINUTE), set.format(HOUR_MINUTE))
        } else {
            context.getString(R.string.sun_times_none)
        }
    }

    /** Thumb in that moment's sky colour; the dome's spoken description. */
    fun showSun(context: Context, thumb: GradientDrawable, dome: View, date: LocalDate, minutes: Int) {
        val sun = SunMoon.sun(date.atStartOfDay(SunMoon.SEOUL).plusMinutes(minutes.toLong()))
        thumb.setColor(SkyPalette.accent(sun.altitude, sun.azimuth < 180))
        val clock = context.getString(R.string.clock_time, minutes / 60, minutes % 60)
        dome.contentDescription = if (sun.altitude > 0) {
            context.getString(R.string.sky_day, clock, sun.altitude.toInt())
        } else {
            context.getString(R.string.sky_night, clock)
        }
    }
}

/**
 * The time card's "현재 시각" / "선택 시각": it follows now after start-up and the
 * "현재 시각" button, and stops as soon as the user moves the slider or picks a date.
 */
object TimeCardLabel {
    enum class Change { NOW, SLIDER_BY_USER, SLIDER_BY_CODE, DATE_PICKED }

    fun followsNow(following: Boolean, change: Change): Boolean = when (change) {
        Change.NOW -> true
        Change.SLIDER_BY_USER, Change.DATE_PICKED -> false
        Change.SLIDER_BY_CODE -> following
    }

    fun label(following: Boolean): Int = if (following) R.string.time_now else R.string.time_selected
}
