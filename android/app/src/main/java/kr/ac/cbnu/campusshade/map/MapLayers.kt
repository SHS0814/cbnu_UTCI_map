package kr.ac.cbnu.campusshade.map

import org.maplibre.android.maps.Style

/**
 * Every data layer of the map, added in drawing order once the base style is loaded.
 *
 * Shadows and buildings go under the base map's labels; the felt-temperature
 * heatmap is added on its first response, under the shadows.
 */
class MapLayers(style: Style) {
    val shadows = ShadowLayer(style)
    val buildings = BuildingLayer(style)
    val heatmap = HeatmapLayer(style)
}
