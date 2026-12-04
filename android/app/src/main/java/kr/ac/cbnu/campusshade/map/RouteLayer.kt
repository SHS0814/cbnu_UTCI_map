package kr.ac.cbnu.campusshade.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.RectF
import androidx.core.content.ContextCompat
import kr.ac.cbnu.campusshade.LngLat
import kr.ac.cbnu.campusshade.MapStyle
import kr.ac.cbnu.campusshade.Place
import kr.ac.cbnu.campusshade.Places
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.RouteOption
import kr.ac.cbnu.campusshade.RoutePlan
import kr.ac.cbnu.campusshade.RouteStyle
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.toColor
import org.maplibre.android.style.expressions.Expression.zoom
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconAnchor
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.lineCap
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineJoin
import org.maplibre.android.style.layers.PropertyFactory.lineOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Walking routes (/api/route) and their start/end pins, over the labels.
 * Every route is a solid line in its own colour (RouteStyle.colorOf, the dot
 * on its card): the selected one on top, full strength over a white casing
 * with its sunny stretches (exposure) painted orange, the others thinner and
 * faint underneath; a small bubble over the selected line
 * tells its sun (or shade) difference from the shortest. Lines are
 * walkway-thin (RouteStyle) so the paths under them stay visible. The pins are
 * teardrops whose tip points at the place.
 */
class RouteLayer(private val style: Style, context: Context) {
    init {
        style.addSource(GeoJsonSource(MapStyle.ROUTE_SOURCE, EMPTY_FEATURE_COLLECTION))
        style.addLayer(
            LineLayer(MapStyle.ROUTE_OTHER_LAYER, MapStyle.ROUTE_SOURCE)
                .withFilter(eq(get("selected"), literal(false)))
                .withProperties(
                    lineColor(toColor(get("color"))),
                    lineWidth(zoomWidth(RouteStyle.LINE_WIDTH, RouteStyle.OTHER_WIDTH_SCALE)),
                    lineOpacity(RouteStyle.OTHER_OPACITY),
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                )
        )
        style.addLayer(
            LineLayer(MapStyle.ROUTE_CASING_LAYER, MapStyle.ROUTE_SOURCE)
                .withFilter(eq(get("selected"), literal(true)))
                .withProperties(
                    lineColor(RouteStyle.CASING_COLOR),
                    lineWidth(zoomWidth(RouteStyle.CASING_WIDTH)),
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                )
        )
        style.addLayer(
            LineLayer(MapStyle.ROUTE_LAYER, MapStyle.ROUTE_SOURCE)
                .withFilter(eq(get("selected"), literal(true)))
                .withProperties(
                    lineColor(toColor(get("color"))),
                    lineWidth(zoomWidth(RouteStyle.LINE_WIDTH)),
                    lineOpacity(RouteStyle.LINE_OPACITY),
                    lineCap(Property.LINE_CAP_ROUND),
                    lineJoin(Property.LINE_JOIN_ROUND),
                )
        )
        style.addSource(GeoJsonSource(MapStyle.ROUTE_SUN_SOURCE, EMPTY_FEATURE_COLLECTION))
        style.addLayer(
            LineLayer(MapStyle.ROUTE_SUN_LAYER, MapStyle.ROUTE_SUN_SOURCE).withProperties(
                lineColor(MapStyle.routeSunColor),
                lineWidth(zoomWidth(RouteStyle.LINE_WIDTH)),
                lineCap(Property.LINE_CAP_BUTT),
                lineJoin(Property.LINE_JOIN_ROUND),
            )
        )
        style.addSource(GeoJsonSource(MapStyle.ROUTE_BUBBLE_SOURCE, EMPTY_FEATURE_COLLECTION))
        style.addLayer(
            SymbolLayer(MapStyle.ROUTE_BUBBLE_LAYER, MapStyle.ROUTE_BUBBLE_SOURCE).withProperties(
                iconImage(MapStyle.ROUTE_BUBBLE_IMAGE),
                iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            )
        )
        ContextCompat.getDrawable(context, R.drawable.ic_route_pin_start)?.let { style.addImage(RouteStyle.PIN_START_IMAGE, it) }
        ContextCompat.getDrawable(context, R.drawable.ic_route_pin_end)?.let { style.addImage(RouteStyle.PIN_END_IMAGE, it) }
        style.addSource(GeoJsonSource(MapStyle.ROUTE_POINT_SOURCE, EMPTY_FEATURE_COLLECTION))
    }

    /**
     * The pins' layer, added last (MapLayers) so nothing, not even a sensor dot,
     * covers a pin's tip.
     */
    fun addPinLayer() {
        style.addLayer(
            SymbolLayer(MapStyle.ROUTE_POINT_LAYER, MapStyle.ROUTE_POINT_SOURCE).withProperties(
                iconImage(match(get("role"), literal(RouteStyle.PIN_END_IMAGE), stop("start", RouteStyle.PIN_START_IMAGE))),
                // 핀 끝(그림의 아래 가운데)이 좌표를 가리킨다.
                iconAnchor(Property.ICON_ANCHOR_BOTTOM),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
            )
        )
    }

    /**
     * Draws [routes] each in its own colour, [selected] on top at full strength
     * (sunny stretches orange when it has exposure) and the rest thin and faint;
     * [bubble] goes halfway along
     * the selected route, none when null.
     */
    fun showRoutes(routes: List<RouteOption>, selected: String?, bubble: Bitmap?) {
        val ordered = routes.sortedBy { it.kind == selected }
        source(MapStyle.ROUTE_SOURCE)?.setGeoJson(collection(ordered.map { line(it.coordinates, it.kind, it.kind == selected, RouteStyle.colorOf(it.kind, it.mode)) }))
        val chosen = routes.firstOrNull { it.kind == selected }
        val sunny = chosen?.let { RoutePlan.pieces(it) { e -> e.sun == true } }.orEmpty()
        source(MapStyle.ROUTE_SUN_SOURCE)?.setGeoJson(collection(sunny.map { line(it, chosen!!.kind, true, MapStyle.routeSunColor) }))
        val mid = chosen?.let { RoutePlan.midpoint(it) }
        if (bubble != null && mid != null) {
            style.addImage(MapStyle.ROUTE_BUBBLE_IMAGE, bubble)
            source(MapStyle.ROUTE_BUBBLE_SOURCE)?.setGeoJson(collection(listOf(point(mid))))
        } else {
            source(MapStyle.ROUTE_BUBBLE_SOURCE)?.setGeoJson(EMPTY_FEATURE_COLLECTION)
        }
    }

    fun clearRoutes() = showRoutes(emptyList(), null, null)

    fun showEnds(start: Place?, end: Place?) {
        source(MapStyle.ROUTE_POINT_SOURCE)?.setGeoJson(Places.endpointsGeoJson(start, end))
    }

    /** The kind of the route line within [slop] px of [screen], selected one first; null when none. */
    fun routeAt(map: MapLibreMap, screen: PointF, slop: Float): String? {
        val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
        return map.queryRenderedFeatures(box, MapStyle.ROUTE_LAYER, MapStyle.ROUTE_SUN_LAYER, MapStyle.ROUTE_OTHER_LAYER)
            .firstNotNullOfOrNull { f -> f.getStringProperty("kind") }
    }

    private fun source(id: String) = style.getSourceAs<GeoJsonSource>(id)

    private fun zoomWidth(stops: List<Pair<Float, Float>>, scale: Float = 1f): Expression =
        interpolate(exponential(RouteStyle.WIDTH_BASE), zoom(), *stops.map { (z, w) -> stop(z, w * scale) }.toTypedArray())

    private fun coordinates(line: List<LngLat>) = JSONArray(line.map { JSONArray().put(it.lon).put(it.lat) })

    private fun line(line: List<LngLat>, kind: String, selected: Boolean, color: Int) = JSONObject()
        .put("type", "Feature")
        .put("geometry", JSONObject().put("type", "LineString").put("coordinates", coordinates(line)))
        .put("properties", JSONObject().put("kind", kind).put("selected", selected).put("color", RouteStyle.hex(color)))

    private fun point(p: LngLat) = JSONObject()
        .put("type", "Feature")
        .put("geometry", JSONObject().put("type", "Point").put("coordinates", JSONArray().put(p.lon).put(p.lat)))
        .put("properties", JSONObject())

    private fun collection(features: List<JSONObject>) =
        JSONObject().put("type", "FeatureCollection").put("features", JSONArray(features)).toString()
}
