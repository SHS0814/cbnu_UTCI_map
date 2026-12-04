package kr.ac.cbnu.campusshade.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kr.ac.cbnu.campusshade.UtciPalette
import kr.ac.cbnu.campusshade.databinding.SheetWeatherBinding

/**
 * The map legend inside the "현재 날씨" sheet: with the heatmap, the UTCI stress
 * bands in the heatmap's colours; with shadows only the map's status (sun
 * altitude) and wind lines, which MainActivity fills.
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

    /** Heatmap (true) or shadows on the map. */
    fun showHeatmap(on: Boolean) {
        sheet.legendTitle.text = if (on) "체감온도 범례" else "지도 정보"
        sheet.legend.visibility = if (on) View.VISIBLE else View.GONE
    }
}
