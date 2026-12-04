package kr.ac.cbnu.campusshade.ui

import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.LinearLayout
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
    }

    /** The tab was opened: refresh the "n초 전" times. */
    fun onShown() = showStatus()

    private fun showStatus() {
        binding.bleCollectNote.text = BleStatusText.describe(status)
        val details = if (status.state == BleStatus.State.OFF && status.readings == 0) emptyList()
        else BleStatusText.details(status) + activity.getString(R.string.sensors_sender, BleCollector.senderId(activity))
        binding.bleDetails.text = details.joinToString("\n")
        val now = System.currentTimeMillis()
        binding.nearbyList.text = if (status.nearby.isEmpty()) activity.getString(R.string.sensors_nearby_none)
        else status.nearby.joinToString("\n") { BleStatusText.nearbyRow(it, now) }
    }

    /** The campus sensors from /api/sensors, or null when they could not be loaded. */
    fun showCampusSensors(sites: List<SensorSite>?) {
        val list = binding.campusSensorsList
        list.removeAllViews()
        binding.campusSensorsNote.setText(
            when {
                sites == null -> R.string.sensors_campus_empty
                else -> R.string.sensors_campus_note
            }
        )
        val density = activity.resources.displayMetrics.density
        val pad = (20 * density).toInt()
        val stale = ContextCompat.getColor(activity, R.color.text_hint)
        sites.orEmpty().sortedBy { it.name }.forEach { site ->
            val row = TextView(activity).apply {
                // 지난 값(fresh=false)은 아래 줄만 흐리게.
                val line = SensorInfo.listLine(site)
                text = SpannableString("${site.name}\n$line").apply {
                    if (SensorInfo.isStale(site)) setSpan(ForegroundColorSpan(stale), length - line.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                gravity = Gravity.CENTER_VERTICAL
                minHeight = (52 * density).toInt()
                setPadding(pad, (6 * density).toInt(), pad, (6 * density).toInt())
                setTextColor(ContextCompat.getColor(activity, R.color.text_primary))
                textSize = 14f
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { onOpenSensor(site) }
            }
            list.addView(row, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
    }

    /**
     * The line about the sensor server's live values: [failed] when the last
     * fetch failed (off campus Wi-Fi), else the whole-degree note once there are
     * live values; hidden before the first answer.
     */
    fun showLiveStatus(failed: Boolean, hasLive: Boolean) {
        val note = binding.campusSensorsLiveNote
        when {
            failed -> note.setText(R.string.sensors_live_offline)
            hasLive -> note.setText(R.string.sensors_live_note)
        }
        note.visibility = if (failed || hasLive) android.view.View.VISIBLE else android.view.View.GONE
    }

    fun dispose() = collector.removeListener(listener)
}
