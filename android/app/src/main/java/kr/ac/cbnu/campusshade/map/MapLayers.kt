package kr.ac.cbnu.campusshade.map

import android.content.Context
import org.maplibre.android.maps.Style

/**
 * Every data layer of the map, added in drawing order once the base style is loaded.
 *
 * Satellite photos, shadows and buildings go under the base map's labels; the
 * felt-temperature heatmap is added on its first response, under the shadows
 * and over the photos. Wind arrows sit just over the buildings; routes and the
 * sensors are drawn over the labels, and the route pins over everything.
 * Friends' squares (opt-in, friends/) are added only once a friend shares,
 * under the route pins.
 */
class MapLayers(private val style: Style, context: Context) {
    private val density = context.resources.displayMetrics.density
    val satellite = SatelliteLayer(style)
    val shadows = ShadowLayer(style)
    val buildings = BuildingLayer(style)
    val heatmap = HeatmapLayer(style)
    val wind = WindLayer(style, context)
    val routes = RouteLayer(style, context)
    val sensors = SensorLayer(style)

    /** Friend squares; null until [friendLayer] is first called (never for users who never opt in). */
    var friends: FriendLayer? = null
        private set

    init {
        // 출발·도착 핀은 센서 점보다도 위에 그린다.
        routes.addPinLayer()
    }

    fun friendLayer(): FriendLayer = friends ?: FriendLayer(style, density).also { friends = it }

    fun dropFriends() {
        friends?.remove()
        friends = null
    }
}
