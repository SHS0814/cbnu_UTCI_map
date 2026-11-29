package kr.ac.cbnu.campusshade.map

import org.maplibre.android.maps.Style

/** Every data layer of the map, added in drawing order once the base style is loaded. */
class MapLayers(style: Style) {
    val buildings = BuildingLayer(style)
}
