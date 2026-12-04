package kr.ac.cbnu.campusshade.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kr.ac.cbnu.campusshade.LegendPointer
import kr.ac.cbnu.campusshade.UtciPalette
import kr.ac.cbnu.campusshade.databinding.SheetWeatherBinding

/**
 * The map legend inside the "현재 날씨" sheet: with the heatmap, the UTCI stress
 * bands in the heatmap's colours with a ▼ at the campus-wide mean felt
 * temperature ([pointAt]); with shadows only the title.
 */
class Legend(private val sheet: SheetWeatherBinding) {
    init {
        val container = sheet.legend
        val density = container.resources.displayMetrics.density
        UtciPalette.legend.forEach { (label, value) ->
            val background = UtciPalette.colorFor(value)
            container.addView(
                TextView(container.context).apply {
                    text = label
                    textSize = 11f
                    gravity = Gravity.CENTER
                    setBackgroundColor(background)
                    setTextColor(
                        if (ColorUtils.calculateLuminance(background) > 0.45) 0xFF1F2937.toInt()
                        else 0xFFFFFFFF.toInt()
                    )
                    setPadding(0, (5 * density).toInt(), 0, (5 * density).toInt())
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        showHeatmap(true)
    }

    private var heatmap = true
    private var mean = Double.NaN

    /** Heatmap (true) or shadows on the map. */
    fun showHeatmap(on: Boolean) {
        heatmap = on
        sheet.legendTitle.text = if (on) "체감온도 범례" else "지도 정보"
        sheet.legend.visibility = if (on) View.VISIBLE else View.GONE
        updatePointer()
    }

    /** Points the ▼ at the campus mean felt temperature (UTCI, °C); NaN hides it. */
    fun pointAt(utci: Double) {
        mean = utci
        updatePointer()
    }

    private fun updatePointer() {
        val row = sheet.legendPointerRow
        val fraction = LegendPointer.fraction(mean)
        if (!heatmap || fraction.isNaN()) {
            row.visibility = View.GONE
            return
        }
        sheet.legendPointer.text = "평균 ${"%.1f".format(mean)}°\n▼"
        row.visibility = View.VISIBLE
        // 색 띠 폭을 안 뒤에 ▼ 가운데를 그 자리에 맞춘다 (양 끝에서는 글이 잘리지 않게 안쪽으로).
        row.post {
            val pointer = sheet.legendPointer
            val x = (fraction * sheet.legend.width).toFloat() - pointer.width / 2f
            pointer.translationX = x.coerceIn(0f, (row.width - pointer.width).toFloat().coerceAtLeast(0f))
        }
    }
}
