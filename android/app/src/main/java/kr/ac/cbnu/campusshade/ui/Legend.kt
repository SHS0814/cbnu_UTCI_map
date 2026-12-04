package kr.ac.cbnu.campusshade.ui

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import kr.ac.cbnu.campusshade.LegendChip
import kr.ac.cbnu.campusshade.UtciPalette
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding

/**
 * The legend chip at the bottom left of the map ([LegendChip]): folded it is
 * just its name; a tap unfolds the UTCI stress bands in the heatmap's colours
 * (with the heatmap only) and the map's status and wind lines.
 */
class Legend(private val binding: ActivityMainBinding) {
    private var heatmap = true
    private var expanded = false

    init {
        val container = binding.legend
        val density = container.resources.displayMetrics.density
        UtciPalette.legend.forEach { (label, value) ->
            val background = UtciPalette.colorFor(value)
            container.addView(
                TextView(container.context).apply {
                    text = label
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setBackgroundColor(background)
                    setTextColor(
                        if (ColorUtils.calculateLuminance(background) > 0.45) 0xFF1F2937.toInt()
                        else 0xFFFFFFFF.toInt()
                    )
                    setPadding(0, (3 * density).toInt(), 0, (3 * density).toInt())
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
        binding.legendCard.setOnClickListener { expanded = !expanded; update() }
        update()
    }

    /** Heatmap (true) or shadows on the map. */
    fun showHeatmap(on: Boolean) {
        heatmap = on
        update()
    }

    private fun update() {
        binding.legendTitle.text = LegendChip.title(heatmap, expanded)
        binding.legendDetails.visibility = if (expanded) View.VISIBLE else View.GONE
        binding.legend.visibility = if (LegendChip.showsBands(heatmap, expanded)) View.VISIBLE else View.GONE
    }
}
