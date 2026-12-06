package kr.ac.cbnu.campusshade.map

import android.graphics.Color
import android.graphics.PointF
import android.graphics.RectF
import kr.ac.cbnu.campusshade.MapStyle
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circlePitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.textAnchor
import org.maplibre.android.style.layers.PropertyFactory.textColor
import org.maplibre.android.style.layers.PropertyFactory.textField
import org.maplibre.android.style.layers.PropertyFactory.textFont
import org.maplibre.android.style.layers.PropertyFactory.textHaloColor
import org.maplibre.android.style.layers.PropertyFactory.textHaloWidth
import org.maplibre.android.style.layers.PropertyFactory.textOffset
import org.maplibre.android.style.layers.PropertyFactory.textSize
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource

/**
 * Friends sharing their location (friends/): teal dots with a white ring and
 * the nickname under them, over the sensors and under the route pins. Added
 * only once a friend shares (MapLayers.friendLayer) and removed with the ID.
 */
class FriendLayer(private val style: Style) {
    init {
        style.addSource(GeoJsonSource(MapStyle.FRIEND_SOURCE, EMPTY_FEATURE_COLLECTION))
        addUnderPins(
            CircleLayer(MapStyle.FRIEND_LAYER, MapStyle.FRIEND_SOURCE).withProperties(
                circleRadius(7f),
                circleColor(MapStyle.friendColor),
                circleStrokeColor(Color.WHITE),
                circleStrokeWidth(2.5f),
                circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            )
        )
        addUnderPins(
            SymbolLayer(MapStyle.FRIEND_LABEL_LAYER, MapStyle.FRIEND_SOURCE).withProperties(
                textField(get("nickname")),
                textFont(MapStyle.labelFont),
                textSize(12f),
                textColor(MapStyle.friendColor),
                textHaloColor(Color.WHITE),
                textHaloWidth(1.5f),
                textAnchor(Property.TEXT_ANCHOR_TOP),
                textOffset(arrayOf(0f, 0.9f)),
            )
        )
    }

    private fun addUnderPins(layer: Layer) {
        if (style.getLayer(MapStyle.ROUTE_POINT_LAYER) != null) style.addLayerBelow(layer, MapStyle.ROUTE_POINT_LAYER)
        else style.addLayer(layer)
    }

    /** 지도 설정의 친구 위치 숨김/표시. 숨긴 레이어는 탭 검사([friendAt])에도 걸리지 않는다. */
    fun setVisible(visible: Boolean) {
        val visibility = visibleIf(visible)
        style.getLayer(MapStyle.FRIEND_LAYER)?.setProperties(visibility)
        style.getLayer(MapStyle.FRIEND_LABEL_LAYER)?.setProperties(visibility)
    }

    fun show(geoJson: String) {
        style.getSourceAs<GeoJsonSource>(MapStyle.FRIEND_SOURCE)?.setGeoJson(geoJson)
    }

    /** The user_id of the friend dot within [slop] px of [screen], if any. */
    fun friendAt(map: MapLibreMap, screen: PointF, slop: Float): String? {
        val box = RectF(screen.x - slop, screen.y - slop, screen.x + slop, screen.y + slop)
        return map.queryRenderedFeatures(box, MapStyle.FRIEND_LAYER).firstNotNullOfOrNull {
            if (it.hasProperty("user_id")) it.getStringProperty("user_id") else null
        }
    }

    fun remove() {
        style.removeLayer(MapStyle.FRIEND_LABEL_LAYER)
        style.removeLayer(MapStyle.FRIEND_LAYER)
        style.removeSource(MapStyle.FRIEND_SOURCE)
    }
}
