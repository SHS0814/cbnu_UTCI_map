package kr.ac.cbnu.campusshade.ui

import android.graphics.Color
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.Sky
import kr.ac.cbnu.campusshade.SunMoon
import kr.ac.cbnu.campusshade.WeatherDetail
import kr.ac.cbnu.campusshade.WeatherIcon
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.SheetWeatherBinding
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * The current-weather card (/api/weather) and the "현재 날씨" bottom sheet it
 * opens when tapped. Both always show the latest observation, whatever time the
 * map shows; [mapIsNow] says whether the map is at now, and if not the sheet
 * says the map follows the chosen time.
 */
class WeatherCard(
    private val activity: AppCompatActivity,
    private val binding: ActivityMainBinding,
    private val mapIsNow: () -> Boolean,
) {
    /** The last observation shown, for the sheet. */
    private class Observation(
        val station: String?,
        val observedAt: LocalDateTime?,
        val tempC: Double,
        val humidityPct: Double,
        val windMs: Double,
        val cloudFraction: Double,
    )

    private var detail: Observation? = null
    /** The sheet's views; the map legend and status lines live in it too ([Legend]). */
    val sheet by lazy { SheetWeatherBinding.inflate(activity.layoutInflater) }
    private val dialog by lazy { BottomSheetDialog(activity).apply { setContentView(sheet.root) } }

    init {
        binding.weatherCard.setOnClickListener { showDetail() }
    }

    /** Keeps the last weather shown when a refresh fails; hides the card if there was none. */
    fun onError() {
        if (detail == null) binding.weatherCard.visibility = View.GONE
    }

    fun show(root: JSONObject) {
        val weather = root.getJSONObject("weather")
        val temp = weather.optDouble("air_temp_c", Double.NaN)
        val cloud = weather.optDouble("cloud_fraction", Double.NaN)
        val altitude = root.optJSONObject("solar")?.optDouble("altitude", Double.NaN) ?: Double.NaN
        val sky = Sky.fromCloudFraction(cloud)
        binding.weatherIcon.setImageResource(
            when (WeatherIcon.of(sky, altitude)) {
                WeatherIcon.SUN -> R.drawable.ic_weather_sun
                WeatherIcon.MOON -> R.drawable.ic_weather_moon
                WeatherIcon.PARTLY_CLOUDY_DAY -> R.drawable.ic_weather_partly_day
                WeatherIcon.PARTLY_CLOUDY_NIGHT -> R.drawable.ic_weather_partly_night
                WeatherIcon.CLOUD -> R.drawable.ic_weather_cloud
            }
        )
        binding.weatherTemp.text = if (temp.isNaN()) activity.getString(R.string.weather_temp_unknown)
        else activity.getString(R.string.weather_temp, temp.roundToInt())
        binding.weatherSky.text = when (sky) {
            Sky.CLEAR -> activity.getString(R.string.weather_clear)
            Sky.PARTLY_CLOUDY -> activity.getString(R.string.weather_partly_cloudy)
            Sky.OVERCAST -> activity.getString(R.string.weather_overcast)
            null -> ""
        }
        val observedAt = weather.optString("observed_at").takeIf { it.isNotEmpty() }?.let {
            runCatching { OffsetDateTime.parse(it).atZoneSameInstant(SEOUL_ZONE).toLocalDateTime() }.getOrNull()
        }
        // latest: 지금은 아직 관측 전이라 가장 최근 관측값을 보여 준다.
        val showObserved = root.optBoolean("latest") && observedAt != null
        binding.weatherObserved.visibility = if (showObserved) View.VISIBLE else View.GONE
        if (showObserved) binding.weatherObserved.text = activity.getString(R.string.weather_observed, observedAt!!.format(MONTH_DAY_TIME))

        val humidity = weather.optDouble("relative_humidity", Double.NaN)
        val wind = weather.optDouble("wind_ms", Double.NaN)
        detail = Observation(
            station = weather.optString("station").takeIf { it.isNotEmpty() },
            observedAt = observedAt,
            tempC = temp,
            humidityPct = humidity,
            windMs = wind,
            cloudFraction = cloud,
        )
        if (dialog.isShowing) fillSheet()
        binding.weatherCard.visibility = View.VISIBLE
    }

    private fun showDetail() {
        detail ?: return
        fillSheet()
        dialog.show()
    }

    fun dismiss() {
        if (detail != null) dialog.dismiss()
    }

    private fun fillSheet() {
        val o = detail ?: return
        sheet.weatherObservedClock.text = o.observedAt?.let { WeatherDetail.observedClock(it) }.orEmpty()
        sheet.weatherMapNote.visibility = if (mapIsNow()) View.GONE else View.VISIBLE

        // 배너: 지금 이 순간의 하늘색과 해·달. 밤하늘이면 흰 글씨.
        sheet.weatherSkyView.setMoment(ZonedDateTime.now(SunMoon.SEOUL))
        val onBanner = if (sheet.weatherSkyView.isDark) Color.WHITE else activity.getColor(R.color.text_primary)
        val temp = WeatherDetail.temperature(o.tempC)
        val skyLine = WeatherDetail.skyLine(o.cloudFraction)
        sheet.weatherBigTemp.text = temp
        sheet.weatherBigTemp.setTextColor(onBanner)
        sheet.weatherSkyLine.text = skyLine.orEmpty()
        sheet.weatherSkyLine.setTextColor(onBanner)
        sheet.weatherSkyLine.alpha = 0.85f
        sheet.weatherBanner.contentDescription =
            activity.getString(R.string.weather_detail_banner_description, temp, skyLine.orEmpty())

        val humidity = WeatherDetail.humidity(o.humidityPct)
        sheet.humidityValue.text = humidity
        sheet.humidityBar.setProgressCompat(WeatherDetail.humidityBar(o.humidityPct), false)
        sheet.humidityCard.contentDescription = activity.getString(R.string.weather_detail_humidity_description, humidity)

        val wind = WeatherDetail.wind(o.windMs)
        val grade = WeatherDetail.windGrade(o.windMs).orEmpty()
        sheet.windValue.text = wind
        sheet.windGrade.text = grade
        sheet.windCard.contentDescription = activity.getString(R.string.weather_detail_wind_description, wind, grade)

        sheet.cloudValue.text = WeatherDetail.cloud(o.cloudFraction)
        sheet.cloudDots.setFilled(WeatherDetail.cloudDots(o.cloudFraction))
        sheet.cloudCard.contentDescription = activity.getString(
            R.string.weather_detail_cloud_description,
            WeatherDetail.cloudTenths(o.cloudFraction)?.toString() ?: WeatherDetail.UNKNOWN,
        )

        sheet.weatherSource.text = listOfNotNull(
            WeatherDetail.source(o.station, o.observedAt)?.let { "ⓘ $it" },
            activity.getString(R.string.weather_detail_basis),
        ).joinToString("\n")
    }

    private companion object {
        val SEOUL_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        val MONTH_DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")
    }
}
