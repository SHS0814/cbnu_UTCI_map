package kr.ac.cbnu.campusshade

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class LiveSensorsTest {
    // Hand-trimmed from GET /sensor/api/map (2026-12-04), names varied on purpose.
    private val fixture = """
        [
          {"sensor":"sensor 33","latitude":36.630931,"longitude":127.454222,"temperature":11,"co2":400,"time":"Fri Dec 04 12:16:03 2026","fresh":true,"mode":"direct"},
          {"sensor":"sensor 02","latitude":36.625661,"longitude":127.45732,"temperature":18,"co2":400,"time":"Wed Nov 11 11:23:23 2026","fresh":false,"mode":"direct"},
          {"sensor":"sensor7","latitude":36.62,"longitude":127.45,"temperature":15,"co2":410,"time":"Fri Dec  4 12:10:00 2026","fresh":true,"mode":"mobile"},
          {"sensor":"Sensor 07","latitude":36.62,"longitude":127.45,"temperature":14,"co2":405,"time":"Fri Dec 04 12:15:00 2026","fresh":true,"mode":"direct"},
          {"sensor":"pws01","latitude":36.6,"longitude":127.4,"temperature":9,"co2":0,"time":"Fri Dec 04 12:00:00 2026","fresh":true,"mode":"direct"},
          {"sensor":"sensor 40","temperature":null,"time":"garbage","mode":"direct"}
        ]
    """.trimIndent()

    @Test fun normalisesNames() {
        assertEquals("sensor 07", LiveSensors.normalizeName("sensor 7"))
        assertEquals("sensor 07", LiveSensors.normalizeName("sensor07"))
        assertEquals("sensor 07", LiveSensors.normalizeName(" Sensor 07 "))
        assertEquals("sensor 15", LiveSensors.normalizeName("sensor 015"))
        assertNull(LiveSensors.normalizeName("pws01"))
        assertNull(LiveSensors.normalizeName("opensrc1"))
        assertNull(LiveSensors.normalizeName("sensor 123"))
        assertNull(LiveSensors.normalizeName(null))
    }

    @Test fun parsesTimes() {
        assertEquals(LocalDateTime.of(2026, 11, 11, 11, 23, 23), LiveSensors.parseTime("Wed Nov 11 11:23:23 2026"))
        assertEquals(LocalDateTime.of(2026, 12, 4, 12, 10, 0), LiveSensors.parseTime("Fri Dec  4 12:10:00 2026"))
        // The weekday is not checked against the date.
        assertEquals(LocalDateTime.of(2026, 12, 4, 12, 10, 0), LiveSensors.parseTime("Mon Dec 04 12:10:00 2026"))
        assertNull(LiveSensors.parseTime("2026-12-04T12:10:00"))
        assertNull(LiveSensors.parseTime("garbage"))
        assertNull(LiveSensors.parseTime(null))
    }

    @Test fun parsesEntriesAndSkipsOtherNames() {
        val live = LiveSensors.parse(fixture)!!
        assertEquals(listOf("sensor 33", "sensor 02", "sensor 07", "sensor 07", "sensor 40"), live.map { it.name })
        val first = live[0]
        assertEquals(36.630931, first.latitude!!, 0.0)
        assertEquals(127.454222, first.longitude!!, 0.0)
        assertEquals(11, first.tempC)
        assertEquals(400, first.co2)
        assertEquals(LocalDateTime.of(2026, 12, 4, 12, 16, 3), first.time)
        assertTrue(first.fresh)
        assertEquals("direct", first.mode)
    }

    @Test fun missingFieldsAreNull() {
        val bare = LiveSensors.parse(fixture)!!.last()
        assertNull(bare.latitude)
        assertNull(bare.longitude)
        assertNull(bare.tempC)
        assertNull(bare.co2)
        assertNull(bare.time)
        assertFalse(bare.fresh)
    }

    @Test fun badJsonIsNull() {
        assertNull(LiveSensors.parse("<html>502</html>"))
        assertNull(LiveSensors.parse("{\"detail\":\"no\"}"))
        assertNull(LiveSensors.parse(""))
        assertEquals(emptyList<LiveSensor>(), LiveSensors.parse("[1, \"x\", null]"))
    }

    @Test fun bestPicksFreshThenLatestThenDirect() {
        val best = LiveSensors.best(LiveSensors.parse(fixture)!!)
        assertEquals(14, best["sensor 07"]!!.tempC) // 12:15 beats 12:10
        val t = LocalDateTime.of(2026, 12, 4, 12, 0)
        val a = LiveSensor("sensor 01", null, null, 10, null, t, fresh = false, mode = "direct")
        val b = LiveSensor("sensor 01", null, null, 11, null, t.minusHours(1), fresh = true, mode = "mobile")
        val c = LiveSensor("sensor 01", null, null, 12, null, t.minusHours(1), fresh = true, mode = "direct")
        assertEquals(12, LiveSensors.best(listOf(a, b, c))["sensor 01"]!!.tempC)
    }

    @Test fun mergeKeepsBaseAndAddsLiveOnly() {
        val base = listOf(
            SensorSite("sensor 02", "sensor 02", 1.0, 2.0, readings = 5),
            SensorSite("sensor 07", "sensor 7", 3.0, 4.0),
            SensorSite("sensor 09", "sensor 09", 5.0, 6.0),
        )
        val merged = LiveSensors.merge(base, LiveSensors.parse(fixture))
        assertEquals(listOf("sensor 02", "sensor 7", "sensor 09", "sensor 33"), merged.map { it.name })
        // Base fields and position stay.
        assertEquals(5L, merged[0].readings)
        assertEquals(1.0, merged[0].latitude, 0.0)
        assertEquals(18, merged[0].live!!.tempC)
        assertEquals(14, merged[1].live!!.tempC)
        assertNull(merged[2].live)
        // Live-only with a position is added; 'sensor 40' has none and is not.
        assertEquals(36.630931, merged[3].latitude, 0.0)
        assertEquals(11, merged[3].live!!.tempC)
    }

    @Test fun mergeWithoutLiveIsTheBase() {
        val base = listOf(SensorSite("sensor 02", "sensor 02", 1.0, 2.0))
        assertEquals(base, LiveSensors.merge(base, null))
        assertEquals(base, LiveSensors.merge(base, emptyList()))
    }

    @Test fun agoAndLine() {
        val now = LocalDateTime.of(2026, 12, 4, 12, 20)
        assertEquals("방금", LiveSensors.ago(now.minusSeconds(30), now))
        assertEquals("3분 전", LiveSensors.ago(LocalDateTime.of(2026, 12, 4, 12, 16, 3), now))
        assertEquals("2시간 전", LiveSensors.ago(now.minusMinutes(150), now))
        assertEquals("11/11 11:23", LiveSensors.ago(LocalDateTime.of(2026, 11, 11, 11, 23, 23), now))
        assertNull(LiveSensors.ago(null, now))
        val live = LiveSensors.parse(fixture)!![0]
        assertEquals("11° · CO₂ 400 · 3분 전", LiveSensors.line(live, now))
        assertEquals("기온 —", LiveSensors.line(live.copy(tempC = null, co2 = null, time = null), now))
    }

    @Test fun geoJsonCarriesLabelAndStale() {
        val now = LocalDateTime.of(2026, 12, 4, 12, 20)
        val sites = LiveSensors.merge(listOf(SensorSite("sensor 02", "sensor 02", 1.0, 2.0), SensorSite("sensor 09", "sensor 09", 5.0, 6.0)), LiveSensors.parse(fixture))
        val features = JSONObject(LiveSensors.geoJson(sites, now)).getJSONArray("features")
        val stale = features.getJSONObject(0)
        assertEquals("sensor 02", stale.getString("id"))
        assertEquals(2.0, stale.getJSONObject("geometry").getJSONArray("coordinates").getDouble(0), 0.0)
        assertEquals("sensor 02", stale.getJSONObject("properties").getString("sensor"))
        assertEquals("sensor 02\n18° · CO₂ 400 · 11/11 11:23", stale.getJSONObject("properties").getString("label"))
        assertTrue(stale.getJSONObject("properties").getBoolean("stale"))
        val none = features.getJSONObject(1).getJSONObject("properties")
        assertEquals("sensor 09", none.getString("label"))
        assertFalse(none.getBoolean("stale"))
    }
}
