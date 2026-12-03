package kr.ac.cbnu.campusshade.map

import android.content.Context
import androidx.core.content.ContextCompat
import kr.ac.cbnu.campusshade.MapStyle
import kr.ac.cbnu.campusshade.Place
import kr.ac.cbnu.campusshade.Places
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.RouteStyle
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.expressions.Expression.all
import org.maplibre.android.style.expressions.Expression.color
import org.maplibre.android.style.expressions.Expression.eq
import org.maplibre.android.style.expressions.Expression.exponential
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.interpolate
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.match
import org.maplibre.android.style.expressions.Expression.stop
import org.maplibre.android.style.expressions.Expression.switchCase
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
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Walking routes (/api/route) and their start/end pins, over the labels to
 * stand out. Lines are walkway-thin (RouteStyle) with a half-transparent
 * casing, so the paths under them stay visible; later routes in the response
 * draw over earlier ones. The pins are teardrops whose tip points at the place.
 */
class RouteLayer(private val style: Style, context: Context) {
    init {
        style.addSource(GeoJsonSource(MapStyle.ROUTE_SOURCE, EMPTY_FEATURE_COLLECTION))
        style.addLayer(
            LineLayer(MapStyle.ROUTE_CASING_LAYER, MapStyle.ROUTE_SOURCE).withProperties(
                lineColor(RouteStyle.CASING_COLOR),
                lineWidth(zoomWidth(RouteStyle.CASING_WIDTH)),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
            )
        )
        style.addLayer(
            LineLayer(MapStyle.ROUTE_LAYER, MapStyle.ROUTE_SOURCE).withProperties(
                lineColor(
                    // 추울 때(mode=cold)의 coolest는 햇볕길이라 따뜻한 색으로 그린다.
                    switchCase(
                        all(eq(get("mode"), literal("cold")), eq(get("kind"), literal("coolest"))),
                        color(MapStyle.routeSunnyColor),
                        match(
                            get("kind"), color(MapStyle.routeShortestColor),
                            stop("balanced", color(MapStyle.routeBalancedColor)),
                            stop("coolest", color(MapStyle.routeCoolestColor)),
                        ),
                    )
                ),
                lineWidth(zoomWidth(RouteStyle.LINE_WIDTH)),
                lineOpacity(RouteStyle.LINE_OPACITY),
                lineCap(Property.LINE_CAP_ROUND),
                lineJoin(Property.LINE_JOIN_ROUND),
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

    /** The routes FeatureCollection, or nothing for null. */
    fun showRoutes(geoJson: String?) {
        style.getSourceAs<GeoJsonSource>(MapStyle.ROUTE_SOURCE)?.setGeoJson(geoJson ?: EMPTY_FEATURE_COLLECTION)
    }

    fun showEnds(start: Place?, end: Place?) {
        style.getSourceAs<GeoJsonSource>(MapStyle.ROUTE_POINT_SOURCE)?.setGeoJson(Places.endpointsGeoJson(start, end))
    }

    private fun zoomWidth(stops: List<Pair<Float, Float>>): Expression =
        interpolate(exponential(RouteStyle.WIDTH_BASE), zoom(), *stops.map { (z, w) -> stop(z, w) }.toTypedArray())
}
