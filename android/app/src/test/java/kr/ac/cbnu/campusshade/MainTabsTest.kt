package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainTabsTest {
    @Test
    fun backReturnsToTheMap() {
        assertNull(MainTabs.backGoesTo(MainTab.MAP))
        assertEquals(MainTab.MAP, MainTabs.backGoesTo(MainTab.TIMETABLE))
        assertEquals(MainTab.MAP, MainTabs.backGoesTo(MainTab.SENSORS))
    }

    @Test
    fun controlsClearTheTabBar() {
        assertEquals(200, MainTabs.bottomClearance(200, 48, tabsHidden = false))
        assertEquals(48, MainTabs.bottomClearance(200, 48, tabsHidden = true))
        assertEquals(48, MainTabs.bottomClearance(0, 48, tabsHidden = false))
    }
}
