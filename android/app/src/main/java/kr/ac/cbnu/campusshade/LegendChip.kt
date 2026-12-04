package kr.ac.cbnu.campusshade

/**
 * The small legend chip over the map that replaced the bottom info bar. Pure
 * Kotlin so it can be unit tested. With the heatmap it is the felt-temperature
 * legend; with shadows there is no colour scale, so it only holds the map's
 * status (sun altitude, wind).
 */
object LegendChip {
    fun title(heatmap: Boolean, expanded: Boolean): String =
        (if (heatmap) "체감온도 범례" else "지도 정보") + if (expanded) " ▴" else " ▾"

    /** The colour bands show only with the heatmap, and only when expanded. */
    fun showsBands(heatmap: Boolean, expanded: Boolean): Boolean = heatmap && expanded
}
