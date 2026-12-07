package kr.ac.cbnu.campusshade.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.util.DisplayMetrics
import kr.ac.cbnu.campusshade.MapStyle
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.iconAllowOverlap
import org.maplibre.android.style.layers.PropertyFactory.iconIgnorePlacement
import org.maplibre.android.style.layers.PropertyFactory.iconImage
import org.maplibre.android.style.layers.PropertyFactory.iconPitchAlignment
import org.maplibre.android.style.layers.PropertyFactory.iconRotationAlignment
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
 * Friends sharing their location (friends/): small teal rounded squares with
 * a white border and the nickname under them, over the sensors and under the
 * route pins. Added only once a friend shares (MapLayers.friendLayer) and
 * removed with the ID. The square faces the screen (viewport aligned) so it
 * stays a crisp square in 3D.
 */
class FriendLayer(private val style: Style, density: Float) {
    init {
        style.addImage(MapStyle.FRIEND_IMAGE, squareIcon(density))
        style.addSource(GeoJsonSource(MapStyle.FRIEND_SOURCE, EMPTY_FEATURE_COLLECTION))
        addUnderPins(
            SymbolLayer(MapStyle.FRIEND_LAYER, MapStyle.FRIEND_SOURCE).withProperties(
                iconImage(MapStyle.FRIEND_IMAGE),
                iconAllowOverlap(true),
                iconIgnorePlacement(true),
                iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_VIEWPORT),
                iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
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
                textOffset(arrayOf(0f, 0.5f)),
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

    /** The user_id of the friend square within [slop] px of [screen], if any. */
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
        style.removeImage(MapStyle.FRIEND_IMAGE)
    }

    private companion object {
        const val SIDE_DP = 7f
        const val CORNER_DP = 1.5f
        const val BORDER_DP = 1.5f

        /** A [SIDE_DP] teal square (corners [CORNER_DP]) with a [BORDER_DP] white border around it, in device pixels. */
        fun squareIcon(density: Float): Bitmap {
            val border = BORDER_DP * density
            val side = SIDE_DP * density
            val corner = CORNER_DP * density
            val size = kotlin.math.ceil(side + border * 2).toInt()
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bitmap.density = (density * DisplayMetrics.DENSITY_DEFAULT).toInt()
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val outer = RectF(0f, 0f, size.toFloat(), size.toFloat())
            paint.color = Color.WHITE
            canvas.drawRoundRect(outer, corner + border, corner + border, paint)
            val inner = RectF(outer.left + border, outer.top + border, outer.right - border, outer.bottom - border)
            paint.color = MapStyle.friendColor
            canvas.drawRoundRect(inner, corner, corner, paint)
            return bitmap
        }
    }
}
