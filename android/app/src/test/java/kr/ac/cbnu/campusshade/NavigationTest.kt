package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos

class NavigationTest {
    private val lat0 = 36.626
    private val lon0 = 127.456
    private val dLat = 1 / 111_195.0
    private val dLon = 1 / (111_195.0 * cos(Math.toRadians(lat0)))
    private fun at(eastM: Double, northM: Double) = LngLat(lon0 + eastM * dLon, lat0 + northM * dLat)

    // East 100 m, then north 100 m: a left turn at 100 m.
    private val lLine = (0..10).map { at(it * 10.0, 0.0) } + (1..10).map { at(100.0, it * 10.0) }

    @Test fun findsALeftAndARightTurn() {
        val t = Navigation.turns(lLine)
        assertEquals(1, t.size)
        assertEquals(TurnSide.LEFT, t[0].side)
        assertEquals(100.0, t[0].atM, 1.0)
        val right = (0..10).map { at(it * 10.0, 0.0) } + (1..10).map { at(100.0, -it * 10.0) }
        assertEquals(TurnSide.RIGHT, Navigation.turns(right).single().side)
    }

    @Test fun gentleBendIsNotATurn() {
        val bend = (0..10).map { at(it * 10.0, 0.0) } + (1..10).map { at(100.0 + it * 10.0, it * 3.0) }
        assertTrue(Navigation.turns(bend).isEmpty())
    }

    @Test fun projectsOntoTheLine() {
        val (along, off) = Navigation.project(lLine, at(50.0, 10.0))
        assertEquals(50.0, along, 1.0)
        assertEquals(10.0, off, 0.5)
    }

    @Test fun remainingAndNextTurn() {
        val s = Navigation.state(lLine, Navigation.turns(lLine), 10.0, at(80.0, 0.0))
        assertEquals(120.0, s.remainingM, 1.5)
        assertEquals(6.0, s.remainingMinutes, 0.1)
        assertEquals(20.0, s.toTurnM!!, 1.5)
        assertEquals("20 m 앞 왼쪽", Navigation.instruction(s))
        // Past the turn: straight on.
        val after = Navigation.state(lLine, Navigation.turns(lLine), 10.0, at(100.0, 40.0))
        assertNull(after.nextTurn)
        assertEquals("도착지까지 직진", Navigation.instruction(after))
    }

    @Test fun offRouteBeyond30m() {
        val turns = Navigation.turns(lLine)
        assertFalse(Navigation.state(lLine, turns, 10.0, at(50.0, 25.0)).offRoute)
        val off = Navigation.state(lLine, turns, 10.0, at(50.0, -35.0))
        assertTrue(off.offRoute)
        assertEquals("경로를 벗어났어요", Navigation.instruction(off))
    }

    @Test fun arrivesWithin20m() {
        val turns = Navigation.turns(lLine)
        assertTrue(Navigation.state(lLine, turns, 10.0, at(100.0, 85.0)).arrived)
        assertFalse(Navigation.state(lLine, turns, 10.0, at(100.0, 70.0)).arrived)
        assertEquals("도착했어요", Navigation.instruction(Navigation.state(lLine, turns, 10.0, at(105.0, 100.0))))
    }

    @Test fun aheadRoundsTo5m() {
        assertEquals("20 m", Navigation.aheadText(21.0))
        assertEquals("25 m", Navigation.aheadText(23.0))
        assertEquals("5 m", Navigation.aheadText(1.0))
    }

    @Test fun remainingTextRoundsMinutesUp() {
        val s = Navigation.state(lLine, Navigation.turns(lLine), 10.0, at(0.0, 0.0))
        assertEquals("200 m · 10분 남음", Navigation.remainingText(s))
        val near = s.copy(remainingM = 30.0, remainingMinutes = 0.3)
        assertEquals("30 m · 1분 남음", Navigation.remainingText(near))
        assertEquals("1.2 km · 15분 남음", Navigation.remainingText(s.copy(remainingM = 1234.0, remainingMinutes = 14.2)))
    }
}
