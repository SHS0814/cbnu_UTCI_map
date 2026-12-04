package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegendChipTest {
    @Test
    fun titleFollowsLayerAndState() {
        assertEquals("체감온도 범례 ▾", LegendChip.title(heatmap = true, expanded = false))
        assertEquals("지도 정보 ▴", LegendChip.title(heatmap = false, expanded = true))
    }

    @Test
    fun bandsOnlyWithTheHeatmapExpanded() {
        assertTrue(LegendChip.showsBands(heatmap = true, expanded = true))
        assertFalse(LegendChip.showsBands(heatmap = true, expanded = false))
        assertFalse(LegendChip.showsBands(heatmap = false, expanded = true))
    }
}
