package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePlanTest {
    // A straight line north from the campus, about 100 m per 0.0009° of latitude.
    private val line = (0..10).map { LngLat(127.456, 36.626 + it * 0.00009) }
    private val length = RoutePlan.cumulative(line).last()

    private fun route(
        kind: String,
        mode: String = "cold",
        walk: Double = 10.0,
        sun: Double = 6.0,
        exposure: List<Exposure>? = null,
    ) = RouteOption(kind, mode, 700.0, 0.0, walk, sun, sun / walk, 1.0, 0.0, line, exposure)

    @Test fun recommendedFollowsTheServerThenBalancedCoolestShortest() {
        assertEquals("coolest", RoutePlan.recommended("coolest", listOf("shortest", "balanced", "coolest")))
        // Unknown or missing names fall back to the app's order.
        assertEquals("balanced", RoutePlan.recommended("fastest", listOf("shortest", "balanced", "coolest")))
        assertEquals("balanced", RoutePlan.recommended(null, listOf("shortest", "balanced", "coolest")))
        assertEquals("coolest", RoutePlan.recommended(null, listOf("shortest", "coolest")))
        assertEquals("shortest", RoutePlan.recommended(null, listOf("shortest")))
        assertNull(RoutePlan.recommended(null, emptyList()))
    }

    @Test fun namesFollowKindAndMode() {
        assertEquals("최단 경로", RoutePlan.name("shortest", "heat"))
        assertEquals("균형 경로", RoutePlan.name("balanced", "cold"))
        assertEquals("그늘길", RoutePlan.name("coolest", "heat"))
        assertEquals("햇볕길", RoutePlan.name("coolest", "cold"))
    }

    @Test fun cardNumbers() {
        assertEquals("11", RoutePlan.minutes(route("shortest", walk = 10.9)))
        assertEquals("1", RoutePlan.minutes(route("shortest", walk = 0.2)))
        assertEquals("788 m", RoutePlan.distance(788.4))
        assertEquals("1.2 km", RoutePlan.distance(1234.0))
        assertEquals("8.8분", RoutePlan.metricMinutes(8.84))
        assertEquals("+0.7분", RoutePlan.diffText(0.7))
        assertEquals("−0.3분", RoutePlan.diffText(-0.3))
        assertNull(RoutePlan.diffText(0.02))
        assertNull(RoutePlan.diffText(null))
    }

    @Test fun sunMetricAgainstTheShortestAndShadeWhenHot() {
        val shortest = route("shortest", sun = 8.1)
        val sunny = route("coolest", sun = 8.8)
        assertEquals(RouteMetric(false, 8.1, null), RoutePlan.metric(shortest, shortest))
        val m = RoutePlan.metric(sunny, shortest)
        assertEquals(8.8, m.minutes, 1e-9)
        assertEquals(0.7, m.diffMinutes!!, 1e-9)
        assertEquals("햇빛 +0.7분", RoutePlan.bubbleText(sunny, shortest))
        assertNull(RoutePlan.bubbleText(shortest, shortest))
        // Hot: shade minutes = walk − sun.
        val hotShortest = route("shortest", mode = "heat", walk = 10.0, sun = 7.0)
        val shady = route("coolest", mode = "heat", walk = 11.0, sun = 5.0)
        val hm = RoutePlan.metric(shady, hotShortest)
        assertTrue(hm.shade)
        assertEquals(6.0, hm.minutes, 1e-9)
        assertEquals(3.0, hm.diffMinutes!!, 1e-9)
        assertEquals("그늘 +3.0분", RoutePlan.bubbleText(shady, hotShortest))
    }

    @Test fun feltTemperatureAgainstTheShortest() {
        val shortest = route("shortest", mode = "heat").copy(meanUtci = 43.1)
        val shady = route("coolest", mode = "heat").copy(meanUtci = 40.4)
        assertEquals("40.4°", RoutePlan.feltText(40.4))
        assertEquals(-2.7, RoutePlan.feltDiff(shady, shortest)!!, 1e-9)
        assertNull(RoutePlan.feltDiff(shortest, shortest))
        assertEquals("−2.7°", RoutePlan.feltDiffText(-2.7))
        assertEquals("+5.3°", RoutePlan.feltDiffText(5.3))
        assertNull(RoutePlan.feltDiffText(0.01))
        assertEquals("체감 −2.7°", RoutePlan.bubbleText(shady, shortest))
        assertNull(RoutePlan.bubbleText(shortest, shortest))
        // Without the shortest's felt temperature there is no difference to show.
        assertNull(RoutePlan.feltDiff(shady, route("shortest")))
    }

    @Test fun barWithoutExposureIsSunThenShade() {
        val bar = RoutePlan.bar(route("shortest"))
        assertEquals(listOf(BarPart.SUN, BarPart.SHADE), bar.map { it.first })
        assertEquals(0.6, bar[0].second, 1e-9)
        assertEquals(0.4, bar[1].second, 1e-9)
        assertEquals(listOf(BarPart.SHADE), RoutePlan.bar(route("shortest", sun = 0.0)).map { it.first })
        assertEquals(listOf(BarPart.SUN), RoutePlan.bar(route("shortest", sun = 10.0)).map { it.first })
    }

    @Test fun barFollowsExposureInWalkingOrderAndMerges() {
        val exposure = listOf(
            Exposure(0.0, 100.0, true, "none"),
            Exposure(100.0, 200.0, true, "none"),
            Exposure(200.0, 300.0, false, "none"),
            Exposure(300.0, 350.0, false, "cold"),
            Exposure(350.0, 400.0, null, "none"),
        )
        val bar = RoutePlan.bar(route("shortest", exposure = exposure))
        assertEquals(listOf(BarPart.SUN, BarPart.SHADE, BarPart.COLD, BarPart.UNKNOWN), bar.map { it.first })
        assertEquals(listOf(0.5, 0.25, 0.125, 0.125), bar.map { it.second })
    }

    @Test fun stressLegend() {
        val noCold = route("shortest", exposure = listOf(Exposure(0.0, 10.0, true, "none")))
        val cold = route("shortest", exposure = listOf(Exposure(0.0, 10.0, true, "cold")))
        assertEquals("추운 구간 없음" to false, RoutePlan.stressLegend("cold", noCold))
        assertEquals("추운 구간" to true, RoutePlan.stressLegend("cold", cold))
        // Without exposure: from the minutes.
        assertEquals("추운 구간" to true, RoutePlan.stressLegend("cold", route("shortest")))
        assertEquals("더운 구간 없음" to false, RoutePlan.stressLegend("heat", route("shortest", mode = "heat")))
        assertNull(RoutePlan.stressLegend("none", route("shortest")))
    }

    @Test fun pointAtAndSlice() {
        assertEquals(line.first(), RoutePlan.pointAt(line, -5.0))
        assertEquals(line.last(), RoutePlan.pointAt(line, length + 5))
        val mid = RoutePlan.pointAt(line, length / 2)
        assertEquals(36.626 + 0.00045, mid.lat, 1e-7)
        val piece = RoutePlan.slice(line, length * 0.25, length * 0.75)
        assertEquals(length / 2, RoutePlan.cumulative(piece).last(), 0.01)
        assertEquals(36.626 + 0.000225, piece.first().lat, 1e-7)
        assertTrue(RoutePlan.slice(line, 30.0, 30.0).isEmpty())
    }

    @Test fun sunnyPiecesAreCutFromTheLine() {
        // Declared length 200 m vs the line's ~100 m: scaled onto the line.
        val exposure = listOf(
            Exposure(0.0, 50.0, true, "none"),
            Exposure(50.0, 100.0, true, "cold"), // sunny too, joins the first piece
            Exposure(100.0, 150.0, false, "none"),
            Exposure(150.0, 200.0, true, "none"),
        )
        val pieces = RoutePlan.pieces(route("shortest", exposure = exposure)) { it.sun == true }
        assertEquals(2, pieces.size)
        assertEquals(length / 2, RoutePlan.cumulative(pieces[0]).last(), 0.01)
        assertEquals(line.first(), pieces[0].first())
        assertEquals(length / 4, RoutePlan.cumulative(pieces[1]).last(), 0.01)
        assertEquals(line.last(), pieces[1].last())
        // No exposure, no pieces (the line stays one colour).
        assertTrue(RoutePlan.pieces(route("shortest")) { it.sun == true }.isEmpty())
    }

    @Test fun midpoint() {
        assertEquals(36.626 + 0.00045, RoutePlan.midpoint(route("shortest"))!!.lat, 1e-7)
    }
}
