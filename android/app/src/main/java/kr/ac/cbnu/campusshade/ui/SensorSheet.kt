package kr.ac.cbnu.campusshade.ui

import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetDialog
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.SensorInfo
import kr.ac.cbnu.campusshade.SensorSite
import kr.ac.cbnu.campusshade.databinding.ItemInfoRowBinding
import kr.ac.cbnu.campusshade.databinding.SheetSensorBinding

/** The bottom sheet a tapped sensor opens: its latest estimated reading (if any) and the site. */
class SensorSheet(private val activity: AppCompatActivity) {
    private val sheet = SheetSensorBinding.inflate(activity.layoutInflater)
    private val dialog = BottomSheetDialog(activity).apply { setContentView(sheet.root) }

    fun show(site: SensorSite) {
        sheet.sensorTitle.text = site.name
        val live = site.live
        if (live != null) {
            // 폰이 센서 서버에서 직접 받은 실시간 값 (LiveSensors). 지난 값은 흐리게.
            fillInfoRows(sheet.sensorReadingRows, SensorInfo.liveRows(live))
            sheet.sensorReadingNote.text = SensorInfo.LIVE_NOTE
        } else {
            fillInfoRows(sheet.sensorReadingRows, SensorInfo.readingRows(site.reading))
            sheet.sensorReadingNote.text =
                SensorInfo.readingNote(site.reading) ?: activity.getString(R.string.sensor_readings_pending)
        }
        sheet.sensorReadingRows.alpha = if (SensorInfo.isStale(site)) STALE_ALPHA else 1f
        fillInfoRows(sheet.sensorSiteRows, SensorInfo.siteRows(site))
        dialog.show()
    }

    fun dismiss() = dialog.dismiss()

    private fun fillInfoRows(container: ViewGroup, rows: List<Pair<String, String>>) {
        container.removeAllViews()
        rows.forEach { (label, value) ->
            val row = ItemInfoRowBinding.inflate(activity.layoutInflater, container, true)
            row.infoLabel.text = label
            row.infoValue.text = value
        }
    }

    private companion object {
        const val STALE_ALPHA = 0.5f
    }
}
