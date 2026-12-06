package kr.ac.cbnu.campusshade.ui

import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ItemMapOptionBinding
import kr.ac.cbnu.campusshade.databinding.SheetMapSettingsBinding

/**
 * The map settings sheet ([MapSettingsDialog]): 3D/2D, satellite/plain base map,
 * heatmap/shadows, wind arrows, sensor sites and (once the friend feature is
 * on) friends' locations, each a pair of picture cards.
 * Each choice is reported as the value the user picked; showing a value
 * changes the cards only.
 */
class MapSettingsPanel(sheet: SheetMapSettingsBinding) {

    var on3dPicked: (Boolean) -> Unit = {}
    var onSatellitePicked: (Boolean) -> Unit = {}
    var onHeatmapPicked: (Boolean) -> Unit = {}
    var onWindPicked: (Boolean) -> Unit = {}
    var onSensorsPicked: (Boolean) -> Unit = {}
    var onFriendsPicked: (Boolean) -> Unit = {}

    private val friendsColumn = sheet.friendsColumn

    // 각 항목은 (true일 때 카드, false일 때 카드) 한 쌍이다.
    private val view = OptionPair(
        R.string.map_settings_view,
        Option(sheet.viewMode3d, R.drawable.preview_3d, R.string.view_3d),
        Option(sheet.viewMode2d, R.drawable.preview_2d, R.string.view_2d),
    ) { on3dPicked(it) }
    private val baseMap = OptionPair(
        R.string.map_settings_base,
        Option(sheet.baseMapSatellite, R.drawable.preview_satellite, R.string.show_satellite),
        Option(sheet.baseMapNormal, R.drawable.preview_basemap, R.string.show_basemap),
    ) { onSatellitePicked(it) }
    private val layer = OptionPair(
        R.string.map_settings_layer,
        Option(sheet.layerHeatmap, R.drawable.preview_heatmap, R.string.show_heatmap),
        Option(sheet.layerShadow, R.drawable.preview_shadow, R.string.show_shadows),
    ) { onHeatmapPicked(it) }
    private val wind = OptionPair(
        R.string.map_settings_wind,
        Option(sheet.windOn, R.drawable.preview_wind_on, R.string.wind_on),
        Option(sheet.windOff, R.drawable.preview_wind_off, R.string.wind_off),
    ) { onWindPicked(it) }
    private val sensors = OptionPair(
        R.string.map_settings_sensors,
        Option(sheet.sensorsOn, R.drawable.preview_sensors_on, R.string.sensors_on),
        Option(sheet.sensorsOff, R.drawable.preview_sensors_off, R.string.sensors_off),
    ) { onSensorsPicked(it) }
    private val friends = OptionPair(
        R.string.map_settings_friends,
        Option(sheet.friendsOn, R.drawable.preview_friends_on, R.string.friends_map_on),
        Option(sheet.friendsOff, R.drawable.preview_friends_off, R.string.friends_map_off),
    ) { onFriendsPicked(it) }

    fun show3d(is3d: Boolean) = view.show(is3d)

    fun showSatellite(satellite: Boolean) = baseMap.show(satellite)

    fun showHeatmap(heatmap: Boolean) = layer.show(heatmap)

    fun showWind(wind: Boolean) = this.wind.show(wind)

    fun showSensors(sensors: Boolean) = this.sensors.show(sensors)

    fun showFriends(friends: Boolean) = this.friends.show(friends)

    /** 친구 위치 항목은 친구 기능을 켠 동안만 보인다; 꺼져 있으면 빈 자리(INVISIBLE)로 둔다. */
    fun setFriendsAvailable(available: Boolean) {
        friendsColumn.visibility = if (available) View.VISIBLE else View.INVISIBLE
    }

    private class Option(val card: ItemMapOptionBinding, @DrawableRes val picture: Int, @StringRes val label: Int)

    /**
     * Two cards of which exactly one is selected, like a radio group. Tapping
     * the other card reports its value; [show] only redraws.
     */
    private class OptionPair(
        @StringRes title: Int,
        private val whenTrue: Option,
        private val whenFalse: Option,
        private val picked: (Boolean) -> Unit,
    ) {
        private var value: Boolean? = null

        init {
            listOf(whenTrue to true, whenFalse to false).forEach { (option, optionValue) ->
                val tile = option.card.optionTile
                val context = tile.context
                option.card.optionImage.setImageResource(option.picture)
                option.card.optionLabel.setText(option.label)
                tile.contentDescription = context.getString(
                    R.string.map_option_description, context.getString(title), context.getString(option.label),
                )
                // 읽어 주기에서는 라디오 버튼처럼 "선택됨/선택 안 됨"을 알린다.
                ViewCompat.setAccessibilityDelegate(tile, object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = android.widget.RadioButton::class.java.name
                        info.isCheckable = true
                        info.isChecked = host.isSelected
                    }
                })
                tile.setOnClickListener { if (value != optionValue) picked(optionValue) }
            }
        }

        fun show(newValue: Boolean) {
            value = newValue
            draw(whenTrue, newValue)
            draw(whenFalse, !newValue)
        }

        // 선택된 카드: 굵은 브랜드색 테두리, 체크 표시, 굵은 이름 (색만으로 구분하지 않는다).
        private fun draw(option: Option, selected: Boolean) {
            val context = option.card.root.context
            val density = context.resources.displayMetrics.density
            option.card.optionTile.isSelected = selected
            option.card.optionCard.strokeColor =
                ContextCompat.getColor(context, if (selected) R.color.brand else R.color.divider)
            option.card.optionCard.strokeWidth = ((if (selected) 2.5f else 1f) * density).toInt()
            option.card.optionCheck.visibility = if (selected) View.VISIBLE else View.GONE
            option.card.optionLabel.setTextColor(
                ContextCompat.getColor(context, if (selected) R.color.brand else R.color.text_secondary),
            )
            option.card.optionLabel.setTypeface(null, if (selected) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        }
    }
}
