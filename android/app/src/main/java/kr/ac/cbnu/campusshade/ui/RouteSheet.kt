package kr.ac.cbnu.campusshade.ui

import android.content.res.ColorStateList
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kr.ac.cbnu.campusshade.BarPart
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.RoutePlan
import kr.ac.cbnu.campusshade.RouteResult
import kr.ac.cbnu.campusshade.RouteStyle
import kr.ac.cbnu.campusshade.RouteSummary
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.ItemRouteOptionBinding

/**
 * The route bottom sheet that rises once a start or an end is chosen: the
 * names, a card per route (selected one outlined), the legend and "안내 시작".
 * Picking a card reports its kind; the sheet only shows what it is given.
 */
class RouteSheet(private val activity: AppCompatActivity, binding: ActivityMainBinding) {
    private val sheet = binding.routeSheetInclude
    private val behavior = BottomSheetBehavior.from(sheet.root)

    var onClear: () -> Unit = {}
    var onSelect: (kind: String) -> Unit = {}
    var onStartNavigation: () -> Unit = {}

    val isShown: Boolean get() = wanted
    private var wanted = false

    init {
        behavior.isFitToContents = true
        behavior.skipCollapsed = false
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
        // 경로가 있는 동안에는 끌어 내려도 사라지지 않고 접히기만 한다 (지우기는 X).
        // 올라온 뒤에 막아야 한다: 숨은 채로 막으면 라이브러리가 접힌 상태로 바꿔 버린다.
        behavior.addBottomSheetCallback(object : BottomSheetBehavior.BottomSheetCallback() {
            override fun onStateChanged(bottomSheet: View, newState: Int) {
                if (wanted && (newState == BottomSheetBehavior.STATE_EXPANDED || newState == BottomSheetBehavior.STATE_COLLAPSED)) {
                    behavior.isHideable = false
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) = Unit
        })
        sheet.routeSheetClose.setOnClickListener { onClear() }
        sheet.startNavButton.setOnClickListener { onStartNavigation() }
        // 시트는 내비게이션 바 아래까지 그려지므로 내용만 위로 민다.
        ViewCompat.setOnApplyWindowInsetsListener(sheet.routeSheetContent) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, (16 * density).toInt() + bars.bottom)
            insets
        }
    }

    private val density get() = activity.resources.displayMetrics.density

    /** Only one end chosen: "출발지 → 도착지" with the missing one, and what to do. */
    fun showPicking(startName: String?, endName: String?) {
        title(startName, endName)
        status(activity.getString(if (startName == null) R.string.route_pick_start_hint else R.string.route_pick_end_hint))
        showRouteParts(false)
        rise()
    }

    fun showLoading(startName: String, endName: String) {
        title(startName, endName)
        status(activity.getString(R.string.route_loading))
        showRouteParts(false)
        rise()
    }

    /** [httpCode] 422 (too far from a path), 503 (no walking network), else a network failure. */
    fun showError(startName: String, endName: String, httpCode: Int?) {
        title(startName, endName)
        status(
            activity.getString(
                when (httpCode) {
                    422 -> R.string.route_failed
                    503 -> R.string.route_unavailable
                    else -> R.string.route_network_error
                }
            )
        )
        showRouteParts(false)
        rise()
    }

    fun showRoutes(startName: String, endName: String, result: RouteResult, selected: String?) {
        title(startName, endName)
        status(null)
        showRouteParts(result.routes.isNotEmpty())
        val shortest = result.shortest
        sheet.routeOptions.removeAllViews()
        result.routes.sortedBy { RoutePlan.RECOMMENDED_ORDER.indexOf(it.kind).let { i -> if (i < 0) 99 else i } }
            .sortedByDescending { it.kind == result.recommended }
            .forEach { route ->
                val card = ItemRouteOptionBinding.inflate(activity.layoutInflater, sheet.routeOptions, true)
                val isSelected = route.kind == selected
                val name = RoutePlan.name(route.kind, route.mode)
                card.routeOptionName.text = name
                val lineColor = RouteStyle.colorOf(route.kind, route.mode)
                card.routeOptionDot.backgroundTintList = ColorStateList.valueOf(lineColor)
                card.routeOptionBadge.visibility = if (route.kind == result.recommended) View.VISIBLE else View.GONE
                card.routeOptionMinutes.text = RoutePlan.minutes(route)
                card.routeOptionDistance.text = RoutePlan.distance(route.lengthM)
                val metric = RoutePlan.metric(route, shortest)
                val label = if (metric.shade) "그늘" else "햇빛"
                val dotColor = if (metric.shade) RouteColors.SHADE_TEXT else RouteColors.SUN
                card.routeOptionMetric.text = SpannableStringBuilder().apply {
                    append("●", ForegroundColorSpan(dotColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    append(" $label ${RoutePlan.metricMinutes(metric.minutes)}")
                }
                val diff = RoutePlan.diffText(metric.diffMinutes)
                card.routeOptionDiff.visibility = if (diff == null) View.GONE else View.VISIBLE
                card.routeOptionDiff.text = diff
                card.routeOptionDiff.setTextColor(dotColor)
                card.routeOptionBar.setParts(RoutePlan.bar(route))
                card.routeOptionCard.setCardBackgroundColor(if (isSelected) 0xFFFFFFFF.toInt() else 0xFFF3F4F6.toInt())
                card.routeOptionCard.strokeColor = lineColor
                card.routeOptionCard.strokeWidth = if (isSelected) (2 * density).toInt() else 0
                card.routeOptionCard.isSelected = isSelected
                card.routeOptionCard.contentDescription = listOfNotNull(
                    name,
                    if (route.kind == result.recommended) "추천" else null,
                    "${RoutePlan.minutes(route)}분",
                    RoutePlan.distance(route.lengthM),
                    "$label ${RoutePlan.metricMinutes(metric.minutes)}",
                    diff?.let { "최단보다 $it" },
                    if (isSelected) "선택됨" else null,
                ).joinToString(", ")
                card.routeOptionCard.setOnClickListener { if (!isSelected) onSelect(route.kind) }
            }
        val note = RouteSummary.note(result.mode, result.routes.size, result.solarAltitude)
        sheet.routeSheetNote.visibility = if (note == null) View.GONE else View.VISIBLE
        sheet.routeSheetNote.text = note
        sheet.routeLegend.text = legend(result, selected)
        rise()
    }

    // 건물 선택 카드가 시트 밑에 깔리지 않도록 잠시 접어 둔 동안 true
    private var folded = false

    /** Folds the sheet to its title while the building card below it is open. */
    fun fold() {
        if (!wanted || behavior.state == BottomSheetBehavior.STATE_COLLAPSED) return
        folded = true
        behavior.state = BottomSheetBehavior.STATE_COLLAPSED
    }

    /** Opens the sheet again if [fold] folded it. */
    fun unfold() {
        if (!folded) return
        folded = false
        if (wanted) behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    fun hide() {
        wanted = false
        folded = false
        behavior.isHideable = true
        behavior.state = BottomSheetBehavior.STATE_HIDDEN
    }


    private fun rise() {
        if (!wanted) {
            wanted = true
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun title(startName: String?, endName: String?) {
        sheet.routeSheetTitle.text = "${startName ?: activity.getString(R.string.route_start_unset)} → " +
            (endName ?: activity.getString(R.string.route_end_unset))
    }

    private fun status(text: String?) {
        sheet.routeSheetStatus.visibility = if (text == null) View.GONE else View.VISIBLE
        sheet.routeSheetStatus.text = text
    }

    private fun showRouteParts(shown: Boolean) {
        val v = if (shown) View.VISIBLE else View.GONE
        sheet.routeOptions.visibility = v
        sheet.routeLegend.visibility = v
        sheet.routeBasis.visibility = v
        sheet.startNavButton.visibility = v
        if (!shown) sheet.routeSheetNote.visibility = View.GONE
    }

    /** "● 햇빛  ● 그늘  ● 추운 구간" (or "추운 구간 없음" in grey without a dot). */
    private fun legend(result: RouteResult, selected: String?): CharSequence {
        val b = SpannableStringBuilder()
        fun item(color: Int?, text: String) {
            if (b.isNotEmpty()) b.append("   ")
            if (color != null) b.append("●", ForegroundColorSpan(color), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE).append(" ")
            b.append(text)
        }
        item(RouteColors.SUN, "햇빛")
        item(RouteColors.SHADE, "그늘")
        RoutePlan.stressLegend(result.mode, result.route(selected))?.let { (text, present) ->
            val color = if (result.mode == RouteSummary.MODE_COLD) RouteColors.COLD else RouteColors.HEAT
            if (present) item(color, text) else item(null, text)
        }
        if (result.route(selected)?.exposure?.let { e -> RoutePlan.bar(result.route(selected)!!).any { it.first == BarPart.UNKNOWN } } == true) {
            item(RouteColors.UNKNOWN, "모름")
        }
        return b
    }
}
