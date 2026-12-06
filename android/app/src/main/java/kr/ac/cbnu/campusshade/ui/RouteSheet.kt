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
import kr.ac.cbnu.campusshade.RouteOption
import kr.ac.cbnu.campusshade.RouteResult
import kr.ac.cbnu.campusshade.RouteSheetState
import kr.ac.cbnu.campusshade.RouteStyle
import kr.ac.cbnu.campusshade.RouteSummary
import kr.ac.cbnu.campusshade.SheetSpot
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.ItemRouteOptionBinding

/**
 * The route bottom sheet that rises once a start or an end is chosen: the
 * names, a card per route (selected one outlined), the legend and "안내 시작".
 * Picking a card reports its kind; the sheet only shows what it is given.
 * Expanded it takes at most 55% of the screen; folded (after a pick) it shows
 * only the picked route's summary with "안내 시작", and a tap there opens it.
 */
class RouteSheet(private val activity: AppCompatActivity, binding: ActivityMainBinding) {
    private val sheet = binding.routeSheetInclude
    private val behavior = BottomSheetBehavior.from(sheet.root)

    var onClear: () -> Unit = {}
    var onSelect: (kind: String) -> Unit = {}
    var onStartNavigation: () -> Unit = {}
    /** How much of the map the sheet covers right now, in px (0 when hidden); follows drags. */
    var onCover: (Int) -> Unit = {}
    private var lastCover = -1

    val isShown: Boolean get() = wanted
    private var wanted = false
    // 경로가 있어 접힌 시트에 요약(routePeek)을 보일 수 있을 때 true
    private var hasRoutes = false
    private var navBarInset = 0
    // 다음에 시트가 이 상태에 멈추면 부른다 (카메라 맞추기).
    private var pending: Pair<Int, (Int) -> Unit>? = null

    /** Where the sheet rests now (dragging counts as expanded). */
    val spot: SheetSpot
        get() = if (behavior.state == BottomSheetBehavior.STATE_COLLAPSED) SheetSpot.COLLAPSED else SheetSpot.EXPANDED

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
                reportCover()
                when (newState) {
                    BottomSheetBehavior.STATE_COLLAPSED -> showPeek(1f)
                    BottomSheetBehavior.STATE_EXPANDED -> showPeek(0f)
                }
                pending?.let { (state, then) ->
                    if (state == newState) {
                        pending = null
                        then(visibleHeight())
                    }
                }
            }

            override fun onSlide(bottomSheet: View, slideOffset: Float) {
                showPeek(1f - slideOffset)
                reportCover()
            }
        })
        sheet.routeSheetClose.setOnClickListener { onClear() }
        sheet.startNavButton.setOnClickListener { onStartNavigation() }
        sheet.routePeekStart.setOnClickListener { onStartNavigation() }
        sheet.routePeek.setOnClickListener { moveTo(RouteSheetState.afterPeekTap()) }
        // 시트는 내비게이션 바 아래까지 그려지므로 내용만 위로 민다.
        ViewCompat.setOnApplyWindowInsetsListener(sheet.routeSheetContent) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            navBarInset = bars.bottom
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, (16 * density).toInt() + bars.bottom)
            // 요약도 내비게이션 바까지 덮어야 밑의 카드가 비치지 않는다.
            sheet.routePeek.setPadding(
                sheet.routePeek.paddingLeft, sheet.routePeek.paddingTop, sheet.routePeek.paddingRight,
                (12 * density).toInt() + bars.bottom,
            )
            updatePeekHeight()
            insets
        }
        // 펼쳐도 화면의 55%까지만: 위의 지도가 보이고 카드는 시트 안에서 스크롤된다.
        val host = sheet.root.parent as View
        host.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) behavior.maxHeight = RouteSheetState.maxHeight(bottom - top)
        }
        sheet.root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePeekHeight()
            reportCover()
        }
    }

    /** Moves the sheet to [to]; [then] gets the height of the sheet over the map once it rests there. */
    fun moveTo(to: SheetSpot, then: ((Int) -> Unit)? = null) {
        if (!wanted) return
        val state = if (to == SheetSpot.COLLAPSED) BottomSheetBehavior.STATE_COLLAPSED else BottomSheetBehavior.STATE_EXPANDED
        if (to == SheetSpot.EXPANDED) folded = false
        if (behavior.state == state) {
            pending = null
            then?.let { sheet.root.post { it(visibleHeight()) } }
        } else {
            pending = then?.let { state to it }
            behavior.state = state
        }
    }

    private fun reportCover() {
        val cover = if (behavior.state == BottomSheetBehavior.STATE_HIDDEN) 0 else visibleHeight()
        if (cover != lastCover) {
            lastCover = cover
            onCover(cover)
        }
    }

    /** How much of the screen the resting sheet covers, in px. */
    private fun visibleHeight(): Int {
        val host = sheet.root.parent as View
        return (host.height - sheet.root.top).coerceAtLeast(0)
    }

    // 접힌 높이: 손잡이 + 요약(경로가 있을 때) 또는 제목·문구, 그리고 내비게이션 바.
    private fun updatePeekHeight() {
        val root = sheet.root
        val target = when {
            hasRoutes -> sheet.routePeek
            sheet.routeSheetStatus.visibility == View.VISIBLE -> sheet.routeSheetStatus
            else -> sheet.routeSheetTitle
        }
        if (target.height == 0) return
        val bottom = IntArray(2).also { target.getLocationInWindow(it) }[1] + target.height -
            IntArray(2).also { root.getLocationInWindow(it) }[1] - root.translationY.toInt()
        // 요약은 내비게이션 바만큼의 여백을 이미 품고 있다.
        val peek = if (hasRoutes) bottom else bottom + (12 * density).toInt() + navBarInset
        if (peek > 0 && peek != behavior.peekHeight) behavior.peekHeight = peek
    }

    // 1이면 접힌 상태: 요약이 내용 위를 덮는다. 펼칠수록 옅어지고, 다 펼치면 손가락도 받지 않는다.
    private fun showPeek(amount: Float) {
        val a = if (hasRoutes) amount.coerceIn(0f, 1f) else 0f
        sheet.routePeek.alpha = a
        sheet.routePeek.visibility = if (a > 0.02f) View.VISIBLE else View.INVISIBLE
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
                // 고른 카드를 다시 눌러도 시트를 접어 지도에서 보게 한다.
                card.routeOptionCard.setOnClickListener { onSelect(route.kind) }
            }
        showPeekSummary(result.route(selected))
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
        pending = null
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

    // 접힌 시트의 요약: 고른 경로의 색 점, 이름, "11분 · 788 m · 햇빛 3.2분", 막대
    private fun showPeekSummary(route: RouteOption?) {
        hasRoutes = route != null
        if (route != null) {
            val name = RoutePlan.name(route.kind, route.mode)
            sheet.routePeekDot.backgroundTintList = ColorStateList.valueOf(RouteStyle.colorOf(route.kind, route.mode))
            sheet.routePeekName.text = name
            val numbers = "${RoutePlan.minutes(route)}분 · ${RoutePlan.distance(route.lengthM)}"
            sheet.routePeekNumbers.text = numbers
            sheet.routePeekBar.setParts(RoutePlan.bar(route))
            sheet.routePeek.contentDescription = "$name, $numbers. 눌러서 경로 목록 펼치기"
        }
        showPeek(if (behavior.state == BottomSheetBehavior.STATE_COLLAPSED) 1f else 0f)
        sheet.root.post { updatePeekHeight() }
    }

    private fun showRouteParts(shown: Boolean) {
        if (!shown) showPeekSummary(null)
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
