package kr.ac.cbnu.campusshade

/** The bottom tabs. Pure Kotlin so it can be unit tested. */
enum class MainTab { MAP, TIMETABLE, SENSORS, FRIENDS }

object MainTabs {
    /**
     * How far the route sheet reaches down behind the tab bar, in dp: the bar's
     * rounded top corners (bg_bottom_tabs) then show the sheet, not the map.
     */
    const val SHEET_UNDERLAP_DP = 16f

    /** Back on another tab goes to the map; on the map it is not the tabs' to handle. */
    fun backGoesTo(tab: MainTab): MainTab? = if (tab == MainTab.MAP) null else MainTab.MAP

    /**
     * What the map controls must keep clear at the bottom: the tab bar while it
     * shows (it already covers the navigation bar), else the navigation bar.
     */
    fun bottomClearance(tabBarHeight: Int, navBarInset: Int, tabsHidden: Boolean): Int =
        if (tabsHidden) navBarInset else maxOf(tabBarHeight, navBarInset)
}
