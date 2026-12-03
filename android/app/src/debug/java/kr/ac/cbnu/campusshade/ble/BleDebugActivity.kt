package kr.ac.cbnu.campusshade.ble

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.switchmaterial.SwitchMaterial

/**
 * Debug builds only: a bare screen to try BLE collection on campus before the
 * menu switch exists. It has its own launcher icon, "BLE 수집 테스트".
 * Turning the switch on uploads real readings to the course server.
 */
class BleDebugActivity : AppCompatActivity() {
    private lateinit var toggleSwitch: SwitchMaterial
    private lateinit var statusText: TextView
    private val toggle = BleCollectToggle(this) { on -> setSwitch(on) }
    private val collector by lazy { BleCollector.get(this) }
    private val listener: (BleStatus) -> Unit = { statusText.text = describe(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        toggleSwitch = SwitchMaterial(this).apply { text = "센서 수집 (실제 서버에 업로드)" }
        statusText = TextView(this).apply {
            setTextIsSelectable(true)
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad)
            addView(toggleSwitch)
            addView(statusText)
        }
        setContentView(ScrollView(this).apply {
            addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        setSwitch(collector.isEnabled)
    }

    private fun setSwitch(on: Boolean) {
        toggleSwitch.setOnCheckedChangeListener(null)
        toggleSwitch.isChecked = on
        toggleSwitch.setOnCheckedChangeListener { _, checked -> if (checked) toggle.turnOn() else toggle.turnOff() }
    }

    override fun onStart() {
        super.onStart()
        collector.addListener(listener)
    }

    override fun onStop() {
        collector.removeListener(listener)
        super.onStop()
    }

    private fun describe(s: BleStatus) = buildString {
        appendLine("state: ${s.state}")
        appendLine("sender: ${BleCollector.senderId(this@BleDebugActivity)}")
        appendLine("lab sensors: ${s.sensorsSeen.sorted().joinToString()}")
        appendLine("opensrc: ${s.opensrcSeen.sorted().joinToString()}")
        appendLine("opensrc upload: ${s.opensrcUpload}  ok: ${s.opensrcUploadsOk}  skipped: ${s.opensrcSkipped}")
        appendLine("last skipped: ${s.lastSkipped ?: "-"}")
        appendLine("readings: ${s.readings}  queued: ${s.queued}  scan restarts: ${s.scanRestarts}")
        appendLine("uploads ok: ${s.uploadsOk}  failed: ${s.uploadsFailed}")
        appendLine("rejected packets: ${s.rejected}")
        appendLine("last rejected: ${s.lastRejected ?: "-"}")
        appendLine("last error: ${s.lastError ?: "-"}")
    }
}
