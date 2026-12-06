package kr.ac.cbnu.campusshade

/**
 * Where on the legend's six equal-width UTCI bands (<9, 9–26, 26–32, 32–38,
 * 38–46, 46+) a felt temperature falls, as 0..1 across the strip. Inside a band
 * it moves linearly; the open-ended bands are taken as 0–9 and 46–54.
 */
object LegendPointer {
    private val edges = doubleArrayOf(0.0, 9.0, 26.0, 32.0, 38.0, 46.0, 54.0)

    fun fraction(utci: Double): Double {
        if (utci.isNaN()) return Double.NaN
        val v = utci.coerceIn(edges.first(), edges.last())
        val bands = edges.size - 1
        val band = (1..bands).first { v <= edges[it] } - 1
        val t = (v - edges[band]) / (edges[band + 1] - edges[band])
        return (band + t) / bands
    }
}
