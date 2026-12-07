package kr.ac.cbnu.campusshade.ui

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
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
import kr.ac.cbnu.campusshade.RoutePick
import kr.ac.cbnu.campusshade.RouteResult
import kr.ac.cbnu.campusshade.RouteRole
import kr.ac.cbnu.campusshade.RouteSheetState
import kr.ac.cbnu.campusshade.RouteStyle
import kr.ac.cbnu.campusshade.RouteSummary
import kr.ac.cbnu.campusshade.SheetSpot
import kr.ac.cbnu.campusshade.UtciPalette
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.ItemRouteOptionBinding

/**
 * The route bottom sheet, always on the map tab (hidden only while navigating):
 * folded to "출발지 → 도착지" and a hint with nothing chosen, then the names, a
 * card per route (selected one outlined), the legend and "안내 시작". Tapping
 * the start or end name asks for "pick on map" of that end ([onPick]).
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
    /** The start or end name in the title was tapped. */
    var onPick: (RouteRole) -> Unit = {}
    /** How much of the map the sheet covers right now, in px (0 when hidden); follows drags. */
    var onCover: (Int) -> Unit = {}
    private var lastCover = -1

    val isShown: Boolean get() = wanted
    private var wanted = false
    // 경로가 있어 접힌 시트에 요약(routePeek)을 보일 수 있을 때 true
    private var hasRoutes = false
    private var navBarInset = 0
    // 지도에서 고르는 중인 끝 (제목의 그 이름을 강조하고, 접힌 시트에 안내 문구를 보인다)
    private var picking: RouteRole? = null
    // 고르기 문구에 가려지기 전의 상태 문구
    private var baseStatus: String? = null
    private val startBackground: Drawable? = sheet.routeSheetStart.background
    private val endBackground: Drawable? = sheet.routeSheetEnd.background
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
        sheet.routeSheetStart.setOnClickListener { onPick(RouteRole.START) }
        sheet.routeSheetEnd.setOnClickListener { onPick(RouteRole.END) }
        sheet.routeSheetTitle.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) sheet.routeSheetTitle.post { fitTitle() }
        }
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
        // 시트는 레이아웃 없이 offsetTopAndBottom으로도 움직인다(처음 자리 잡을 때 등).
        // 그릴 때마다 실제 위치를 다시 알려야 아래 컨트롤이 엉뚱한 높이에 멈추지 않는다.
        sheet.root.viewTreeObserver.addOnPreDrawListener {
            reportCover()
            true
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
        val cover = if (behavior.state == BottomSheetBehavior.STATE_HIDDEN || !sheet.root.isLaidOut) 0 else visibleHeight()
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
        val summary = showsSummary()
        val target = when {
            summary -> sheet.routePeek
            sheet.routeSheetStatus.visibility == View.VISIBLE -> sheet.routeSheetStatus
            else -> sheet.routeSheetTitle
        }
        if (target.height == 0) return
        val bottom = IntArray(2).also { target.getLocationInWindow(it) }[1] + target.height -
            IntArray(2).also { root.getLocationInWindow(it) }[1] - root.translationY.toInt()
        // 요약은 내비게이션 바만큼의 여백을 이미 품고 있다.
        val peek = if (summary) bottom else bottom + (12 * density).toInt() + navBarInset
        if (peek > 0 && peek != behavior.peekHeight) behavior.peekHeight = peek
    }

    // 1이면 접힌 상태: 요약이 내용 위를 덮는다. 펼칠수록 옅어지고, 다 펼치면 손가락도 받지 않는다.
    private fun showPeek(amount: Float) {
        val a = if (showsSummary()) amount.coerceIn(0f, 1f) else 0f
        sheet.routePeek.alpha = a
        sheet.routePeek.visibility = if (a > 0.02f) View.VISIBLE else View.INVISIBLE
    }

    // 고르는 중에는 요약 대신 제목과 '지도에서 …를 눌러 주세요'가 접힌 시트에 보인다.
    private fun showsSummary() = hasRoutes && picking == null

    private val density get() = activity.resources.displayMetrics.density

    /** Nothing chosen: folded to "출발지 → 도착지" (each tappable), without X or hint. */
    fun showEmpty() {
        title(null, null)
        status(null)
        showRouteParts(false)
        rise()
    }

    /**
     * "Pick on map" for [role] (null: stop): its name is outlined, the sheet
     * folds and its status line says to tap the map.
     */
    fun showPick(role: RouteRole?) {
        picking = role
        sheet.routeSheetStart.background = if (role == RouteRole.START) activity.getDrawable(R.drawable.bg_route_pick) else startBackground
        sheet.routeSheetEnd.background = if (role == RouteRole.END) activity.getDrawable(R.drawable.bg_route_pick) else endBackground
        describeTitle()
        status(baseStatus)
        showPeek(if (behavior.state == BottomSheetBehavior.STATE_COLLAPSED) 1f else 0f)
        if (role != null) moveTo(SheetSpot.COLLAPSED)
        sheet.root.post { updatePeekHeight() }
    }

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
                // 체감온도(경로 평균)를 보여 준다. 서버가 주지 않으면 예전처럼 햇빛/그늘 시간.
                val felt = !route.meanUtci.isNaN()
                val metric = RoutePlan.metric(route, shortest)
                val label: String
                val value: String
                val dotColor: Int
                val diff: String?
                val diffColor: Int
                if (felt) {
                    label = "체감"
                    value = RoutePlan.feltText(route.meanUtci)
                    dotColor = UtciPalette.colorFor(route.meanUtci)
                    val d = RoutePlan.feltDiff(route, shortest)
                    diff = RoutePlan.feltDiffText(d)
                    diffColor = if ((d ?: 0.0) < 0) RouteColors.COLD else RouteColors.HEAT
                } else {
                    label = if (metric.shade) "그늘" else "햇빛"
                    value = RoutePlan.metricMinutes(metric.minutes)
                    dotColor = if (metric.shade) RouteColors.SHADE_TEXT else RouteColors.SUN
                    diff = RoutePlan.diffText(metric.diffMinutes)
                    diffColor = dotColor
                }
                card.routeOptionMetric.text = SpannableStringBuilder().apply {
                    append("●", ForegroundColorSpan(dotColor), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    append(" $label $value")
                }
                card.routeOptionDiff.visibility = if (diff == null) View.GONE else View.VISIBLE
                card.routeOptionDiff.text = diff
                card.routeOptionDiff.setTextColor(diffColor)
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
                    "$label $value",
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
            // 아무것도 고르지 않았으면 펼칠 것이 없으니 접힌 채로 올린다.
            behavior.state = if (isEmpty()) BottomSheetBehavior.STATE_COLLAPSED else BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private var startName: String? = null
    private var endName: String? = null

    private fun isEmpty() = startName == null && endName == null

    private fun title(startName: String?, endName: String?) {
        this.startName = startName
        this.endName = endName
        sheet.routeSheetStart.text = startName ?: activity.getString(R.string.route_start_unset)
        sheet.routeSheetEnd.text = endName ?: activity.getString(R.string.route_end_unset)
        // 아무것도 없으면 지울 것도 없다: X와 '경로' 머리말을 빼서 접힌 시트를 낮게 둔다.
        val empty = isEmpty()
        sheet.routeSheetClose.visibility = if (empty) View.GONE else View.VISIBLE
        sheet.routeSheetLabel.visibility = if (empty) View.GONE else View.VISIBLE
        describeTitle()
        fitTitle()
    }

    private fun describeTitle() {
        fun describe(view: android.widget.TextView, role: RouteRole, name: CharSequence) {
            val unset = activity.getString(if (role == RouteRole.START) R.string.route_start_unset else R.string.route_end_unset)
            view.contentDescription = if (picking == role) {
                activity.getString(R.string.route_picking_description, unset)
            } else {
                activity.getString(
                    if (role == RouteRole.START) R.string.route_pick_start_description else R.string.route_pick_end_description,
                    name,
                )
            }
        }
        describe(sheet.routeSheetStart, RouteRole.START, sheet.routeSheetStart.text)
        describe(sheet.routeSheetEnd, RouteRole.END, sheet.routeSheetEnd.text)
    }

    // 두 이름이 한 줄에 다 들어가지 않으면 짧은 쪽은 그대로, 긴 쪽(둘 다 길면 반씩)이 줄바꿈·말줄임한다.
    private fun fitTitle() {
        val row = sheet.routeSheetTitle
        if (row.width == 0) return
        val start = sheet.routeSheetStart
        val end = sheet.routeSheetEnd
        fun natural(v: android.widget.TextView) =
            kotlin.math.ceil(v.paint.measureText(v.text.toString())).toInt() + v.paddingLeft + v.paddingRight
        val available = row.width - row.paddingLeft - row.paddingRight - sheet.routeSheetArrow.width
        val (startMax, endMax) = RoutePick.titleWidths(available, natural(start), natural(end))
        if (start.maxWidth != startMax) start.maxWidth = startMax
        if (end.maxWidth != endMax) end.maxWidth = endMax
    }

    private fun status(text: String?) {
        baseStatus = text
        val shown = when (picking) {
            RouteRole.START -> activity.getString(R.string.route_tap_start_hint)
            RouteRole.END -> activity.getString(R.string.route_tap_end_hint)
            null -> text
        }
        sheet.routeSheetStatus.visibility = if (shown == null) View.GONE else View.VISIBLE
        sheet.routeSheetStatus.text = shown
    }

    // 접힌 시트의 요약: 고른 경로의 색 점, 이름, "11분 · 788 m · 체감 40.4°", 막대
    private fun showPeekSummary(route: RouteOption?) {
        hasRoutes = route != null
        if (route != null) {
            val name = RoutePlan.name(route.kind, route.mode)
            sheet.routePeekDot.backgroundTintList = ColorStateList.valueOf(RouteStyle.colorOf(route.kind, route.mode))
            sheet.routePeekName.text = name
            val felt = if (route.meanUtci.isNaN()) "" else " · 체감 ${RoutePlan.feltText(route.meanUtci)}"
            val numbers = "${RoutePlan.minutes(route)}분 · ${RoutePlan.distance(route.lengthM)}$felt"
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
