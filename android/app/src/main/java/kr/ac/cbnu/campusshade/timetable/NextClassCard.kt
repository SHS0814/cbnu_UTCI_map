package kr.ac.cbnu.campusshade.timetable

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.databinding.ViewNextClassBinding
import org.maplibre.android.geometry.LatLng
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The small "다음 수업 10:30 경영대학 본관 (N13) · 걸어서 6분" card under the search
 * box, and the timetable's entry in the ≡ menu. It sits inside the search
 * container, so immersive mode hides it with the search box. Shown only when a
 * timetable exists and something starts within 3 h (or started ≤ 10 min ago).
 * Tapping it asks [onRouteTo] for a walk to that building; the ˅ folds it to
 * just the time.
 *
 * [myLocation] is the last known position, or null.
 */
class NextClassCard(
    private val activity: AppCompatActivity,
    private val main: ActivityMainBinding,
    private val myLocation: () -> Location?,
    private val onRouteTo: (Building) -> Unit,
) : DefaultLifecycleObserver {
    private val card = ViewNextClassBinding.inflate(activity.layoutInflater, main.searchContainer, false)
    private val store = TimetableStore(activity)
    private val prefs = activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, TICK_MS) }
    }
    private var entries: List<Entry> = emptyList()
    private var shownBuilding: Building? = null
    // 경로 응답에서 받은 걸어서 걸리는 시간: 그 건물 위치 → 분
    private var routeMinutes: Pair<LatLng, Int>? = null
    private var collapsed: Boolean = prefs.getBoolean(KEY_COLLAPSED, false)

    /** The campus buildings, once the map has them. */
    var buildings: List<Building> = emptyList()
        set(value) {
            field = value
            CampusBuildings.list = value
            refresh()
        }

    // 검색 결과나 선택 카드가 열려 있는 동안은 비켜 준다.
    private val layoutListener = ViewTreeObserver.OnGlobalLayoutListener { updateVisibility() }
    private var wantsVisible = false

    init {
        main.searchContainer.addView(card.root)
        card.root.setOnClickListener { routeToShown() }
        card.nextClassFold.setOnClickListener {
            collapsed = !collapsed
            prefs.edit().putBoolean(KEY_COLLAPSED, collapsed).apply()
            refresh()
        }
        main.settingsDrawer.timetableEntry.setOnClickListener {
            main.drawer.closeDrawers()
            TimetableActivity.open(activity)
        }
        main.root.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
        activity.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) {
        // 시간표 화면에서 돌아오면 다시 읽는다.
        entries = store.load()
        handler.removeCallbacks(tick)
        tick.run()
    }

    override fun onPause(owner: LifecycleOwner) = handler.removeCallbacks(tick)

    override fun onDestroy(owner: LifecycleOwner) {
        handler.removeCallbacksAndMessages(null)
        if (main.root.viewTreeObserver.isAlive) main.root.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
    }

    /**
     * A route arrived for [end] with the chosen option's [walkMinutes]: the card
     * shows it when [end] is the shown building.
     */
    fun showRoute(end: LatLng, walkMinutes: Double?) {
        routeMinutes = walkMinutes?.let { end to it.roundToInt().coerceAtLeast(1) }
        refresh()
    }

    fun refresh() {
        val pick = if (entries.isEmpty()) null else NextClass.pick(entries, LocalDateTime.now(SEOUL))
        if (pick == null) {
            shownBuilding = null
            wantsVisible = false
            updateVisibility()
            return
        }
        val building = buildingOf(pick.entry)
        shownBuilding = building
        val placeName = building?.let { if (it.number == null) it.name else "${it.name} (${it.number})" }
            ?: pick.entry.place.takeIf { it.isNotBlank() }
        val text = if (collapsed) {
            NextClass.label(pick, null, null, null)
        } else {
            val point = building?.let { LatLng(it.latitude, it.longitude) }
            val walk = routeMinutes?.takeIf { point != null && it.first.distanceTo(point) < SAME_PLACE_M }?.second
            val estimate = if (walk == null && point != null) myLocation()?.let { here ->
                NextClass.estimateMinutes(LatLng(here.latitude, here.longitude).distanceTo(point))
            } else null
            NextClass.label(pick, placeName, walk, estimate)
        }
        card.nextClassText.text = text
        card.nextClassFold.rotation = if (collapsed) 0f else 180f
        card.nextClassFold.contentDescription = activity.getString(if (collapsed) R.string.next_class_expand else R.string.next_class_collapse)
        wantsVisible = true
        updateVisibility()
    }

    private fun buildingOf(entry: Entry): Building? =
        RoomMatcher.find(entry.buildingCode, buildings) ?: RoomMatcher.match(entry.place, buildings)

    private fun routeToShown() {
        val building = shownBuilding
        if (building == null) {
            Toast.makeText(activity, R.string.next_class_no_building, Toast.LENGTH_SHORT).show()
            TimetableActivity.open(activity)
            return
        }
        onRouteTo(building)
    }

    private fun updateVisibility() {
        val busy = main.searchResultsCard.visibility == View.VISIBLE || main.selectionCard.visibility == View.VISIBLE
        val visibility = if (wantsVisible && !busy) View.VISIBLE else View.GONE
        if (card.root.visibility != visibility) card.root.visibility = visibility
    }

    private companion object {
        const val KEY_COLLAPSED = "next_class_collapsed"
        const val TICK_MS = 30_000L
        const val SAME_PLACE_M = 30.0
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
