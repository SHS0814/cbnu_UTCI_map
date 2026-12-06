package kr.ac.cbnu.campusshade.ui

import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kr.ac.cbnu.campusshade.MainTab
import kr.ac.cbnu.campusshade.MainTabs
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding

/**
 * The bottom tabs 지도 | 시간표 | 센서 | 친구 in the one activity: the map stays alive
 * underneath and the other tabs cover it. Also keeps the map's floating
 * controls, the route sheet and the other tabs' content clear of the tab bar
 * and the system bars. Back on another tab returns to the map.
 */
class MainTabsUi(activity: AppCompatActivity, private val binding: ActivityMainBinding) {
    var onTabChanged: (MainTab) -> Unit = {}

    var tab: MainTab = MainTab.MAP
        private set

    private var bars = Insets.NONE

    /** The 친구 tab's screen, inflated only on its first visit (FriendsFeature). */
    var friendsScreen: View? = null
        set(value) {
            field = value
            value?.visibility = if (tab == MainTab.FRIENDS) View.VISIBLE else View.GONE
            applyClearance()
        }

    private val backToMap = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() { MainTabs.backGoesTo(tab)?.let { select(it) } }
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity, backToMap)
        binding.bottomTabs.setOnItemSelectedListener { item ->
            show(when (item.itemId) {
                R.id.tabTimetable -> MainTab.TIMETABLE
                R.id.tabSensors -> MainTab.SENSORS
                R.id.tabFriends -> MainTab.FRIENDS
                else -> MainTab.MAP
            })
            true
        }
        binding.bottomTabs.setOnItemReselectedListener { }
        // 지도는 화면 끝까지 채우고, 떠 있는 컨트롤만 시스템 바·화면 컷아웃·아래 탭을 피한다.
        ViewCompat.setOnApplyWindowInsetsListener(binding.overlay) { _, insets ->
            bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            applyClearance()
            insets
        }
        // 경로 시트는 아래 탭 위에 놓이므로 내비게이션 바만큼 더 밀 필요가 없다. 대신 탭의 둥근 모서리
        // 뒤까지 내려가 있으므로(underlap) 그만큼만 내용을 올린다.
        ViewCompat.setOnApplyWindowInsetsListener(binding.routeSheetHost) { _, insets ->
            WindowInsetsCompat.Builder(insets)
                .setInsets(WindowInsetsCompat.Type.systemBars(), insets.getInsets(WindowInsetsCompat.Type.systemBars()).let { Insets.of(it.left, it.top, it.right, sheetUnderlap) })
                .build()
        }
        binding.bottomTabs.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) applyClearance()
        }
    }

    private val sheetUnderlap: Int
        get() = (MainTabs.SHEET_UNDERLAP_DP * binding.root.resources.displayMetrics.density).toInt()

    fun select(target: MainTab) {
        val id = when (target) {
            MainTab.MAP -> R.id.tabMap
            MainTab.TIMETABLE -> R.id.tabTimetable
            MainTab.SENSORS -> R.id.tabSensors
            MainTab.FRIENDS -> R.id.tabFriends
        }
        if (binding.bottomTabs.selectedItemId != id) binding.bottomTabs.selectedItemId = id else show(target)
    }

    private fun show(target: MainTab) {
        val changed = target != tab
        tab = target
        binding.timetableScreen.root.visibility = if (target == MainTab.TIMETABLE) View.VISIBLE else View.GONE
        binding.sensorScreen.root.visibility = if (target == MainTab.SENSORS) View.VISIBLE else View.GONE
        friendsScreen?.visibility = if (target == MainTab.FRIENDS) View.VISIBLE else View.GONE
        backToMap.isEnabled = MainTabs.backGoesTo(target) != null
        if (changed) onTabChanged(target)
    }

    private fun applyClearance() {
        val tabsHeight = binding.bottomTabs.height
        // 몰입 모드에서 탭이 내려가도 여백은 그대로 둔다: 컨트롤도 함께 화면 밖에 있다.
        val bottom = MainTabs.bottomClearance(tabsHeight, bars.bottom, tabsHidden = false)
        binding.overlay.setPadding(bars.left, bars.top, bars.right, bottom)
        val hostParams = binding.routeSheetHost.layoutParams as android.view.ViewGroup.MarginLayoutParams
        val sheetBottom = (tabsHeight - sheetUnderlap).coerceAtLeast(0)
        if (hostParams.bottomMargin != sheetBottom) {
            hostParams.bottomMargin = sheetBottom
            binding.routeSheetHost.layoutParams = hostParams
        }
        // 다른 탭의 내용은 상태바 아래부터 아래 탭 위까지
        listOfNotNull(binding.timetableScreen.root, binding.sensorScreen.root, friendsScreen).forEach {
            it.setPadding(bars.left, bars.top, bars.right, maxOf(tabsHeight, bars.bottom))
        }
    }
}
