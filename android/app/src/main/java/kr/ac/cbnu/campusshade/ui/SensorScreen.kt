package kr.ac.cbnu.campusshade.ui

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kr.ac.cbnu.campusshade.AppSettings
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.SensorInfo
import kr.ac.cbnu.campusshade.SensorSite
import kr.ac.cbnu.campusshade.ble.BleCollectToggle
import kr.ac.cbnu.campusshade.ble.BleCollector
import kr.ac.cbnu.campusshade.ble.BlePermissions
import kr.ac.cbnu.campusshade.ble.BleStatus
import kr.ac.cbnu.campusshade.ble.BleStatusText
import kr.ac.cbnu.campusshade.databinding.ScreenSensorsBinding
import java.util.Locale

/**
 * The 센서 tab: the campus sensors (/api/sensors with the sensor server's live
 * values the phone fetched, LiveSensors; a tap shows one on the map),
 * collecting campus sensor readings with the phone over BLE (switch, status,
 * the counters the old debug screen showed, the sensors heard nearby), and the
 * map and data sources in full.
 *
 * [toggle] must be made by the activity (it registers a permission request).
 */
class SensorScreen(
    private val activity: AppCompatActivity,
    private val binding: ScreenSensorsBinding,
    private val settings: AppSettings,
    private val toggle: BleCollectToggle,
    private val onOpenSensor: (SensorSite) -> Unit,
) {
    private val collector = BleCollector.get(activity)
    private var status = BleStatus()
    private val listener: (BleStatus) -> Unit = { status = it; showStatus() }

    init {
        // 지난번에 켜 두었고 권한이 그대로면 다시 켠다 (블루투스가 꺼져 있으면 상태 줄이 알린다).
        // 권한이 사라졌으면 끈 것으로 돌린다: 권한은 스위치를 켤 때만 묻는다.
        if (settings.bleCollect) {
            if (BlePermissions.missing(activity).isEmpty()) collector.start() else settings.bleCollect = false
        }
        showCollecting(toggle.isOn)
        collector.addListener(listener)
    }

    /** The result of turning collection on or off (after any permission dialog). */
    fun onCollectResult(on: Boolean) {
        settings.bleCollect = on
        showCollecting(on)
    }

    // 스위치는 bleToggle의 결과로만 움직인다 (권한 대화상자 중에 되돌아가지 않게).
    private fun showCollecting(on: Boolean) {
        binding.bleCollectSwitch.setOnCheckedChangeListener(null)
        binding.bleCollectSwitch.isChecked = on
        binding.bleCollectSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked != toggle.isOn) if (checked) toggle.turnOn() else toggle.turnOff()
        }
        // 켜지면 남색 테두리 카드, 카드 어디를 눌러도 스위치처럼.
        binding.bleCollectCard.setBackgroundResource(if (on) R.drawable.bg_ui_card_on else R.drawable.bg_ui_card)
        binding.bleCollectCard.setOnClickListener { binding.bleCollectSwitch.toggle() }
    }

    /** The tab was opened: refresh the "n초 전" times. */
    fun onShown() = showStatus()

    private fun showStatus() {
        val note = BleStatusText.describe(status)
        binding.bleCollectNote.text = note
        binding.bleCollectNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        val details = if (status.state == BleStatus.State.OFF && status.readings == 0) emptyList()
        else BleStatusText.details(status) + activity.getString(R.string.sensors_sender, BleCollector.senderId(activity))
        binding.bleDetails.text = details.joinToString("\n")
        binding.bleDetails.visibility = if (details.isEmpty()) View.GONE else View.VISIBLE
        val now = System.currentTimeMillis()
        binding.nearbyList.text = if (status.nearby.isEmpty()) activity.getString(R.string.sensors_nearby_none)
        else status.nearby.joinToString("\n") { BleStatusText.nearbyRow(it, now) }
    }

    /**
     * The campus sensors from /api/sensors, or null when they could not be
     * loaded: two rounded cards to a row, "SENSOR 01" with a map pin, and the
     * value line under it (old values greyed); a tap shows the sensor on the map.
     */
    fun showCampusSensors(sites: List<SensorSite>?) {
        val list = binding.campusSensorsList
        list.removeAllViews()
        // 목록이 있으면 안내 문구 없이 카드만 보여 준다.
        binding.campusSensorsNote.setText(R.string.sensors_campus_empty)
        binding.campusSensorsNote.visibility = if (sites == null) View.VISIBLE else View.GONE
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        sites.orEmpty().sortedBy { it.name }.chunked(2).forEach { pair ->
            val line = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, site ->
                line.addView(sensorCard(site, ::dp), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i == 0) marginEnd = dp(4) else marginStart = dp(4)
                })
            }
            if (pair.size == 1) {
                line.addView(Space(activity), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = dp(5) })
            }
            list.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
    }

    private fun sensorCard(site: SensorSite, dp: (Int) -> Int): View {
        val ink = ContextCompat.getColor(activity, R.color.ui_ink)
        val grey = ContextCompat.getColor(activity, R.color.ui_caps)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_ui_card_tap)
            // 한 화면에 들어가도록 낮은 카드
            setPadding(dp(14), dp(9), dp(10), dp(10))
            minimumHeight = dp(0)
            isClickable = true
            isFocusable = true
            setOnClickListener { onOpenSensor(site) }
        }
        val top = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(activity).apply {
            text = site.name.uppercase(Locale.ROOT)
            setTextColor(grey)
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_ui_pin)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(18), dp(18)))
        card.addView(top)
        // 값이 없으면 짧은 줄 + "최근 값 없음", 지난 값(fresh=false)은 흐리게.
        val value = SensorInfo.listLine(site)
        val none = site.live == null && site.reading == null
        card.addView(TextView(activity).apply {
            text = if (none) "— $value" else value
            setTextColor(if (none || SensorInfo.isStale(site)) grey else ink)
            textSize = if (none) 12f else 13f
            if (!none) typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        return card
    }

    /**
     * The sensor server's live values: the whole-degree note once there are
     * some. A failed fetch (off campus Wi-Fi) shows nothing here; the cards
     * then say "최근 값 없음" or show the last values greyed.
     */
    @Suppress("UNUSED_PARAMETER")
    fun showLiveStatus(failed: Boolean, hasLive: Boolean) {
        binding.campusSensorsLiveNote.visibility = if (hasLive) View.VISIBLE else View.GONE
    }

    fun dispose() = collector.removeListener(listener)
}
