package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.OffsetDateTime

class SensorInfoTest {
    // /api/sensors properties as org.json hands them over: Int, Double, String.
    private val properties = mapOf<String, Any?>(
        "sensor" to "sensor 01",
        "team" to 2,
        "start" to "2026-09-28T00:00:08+09:00",
        "end" to "2026-10-04T23:59:39+09:00",
        "readings" to 52020,
        "temp_ok_pct" to 100.0,
        "co2_ok_pct" to 76.7,
        // As Places hands a nested JSON object over: a map.
        "reading" to mapOf(
            "measured_at" to "2026-11-24T14:50:04+09:00",
            "fresh" to true,
            "temp_raw_c" to 18.2,
            "offset_c" to 8.5,
            "offset_period" to listOf("2026-11-18", "2026-11-24"),
            "temp_c" to 9.7,
            "estimate" to true,
        ),
    )

    @Test fun parsesEveryProperty() {
        val site = SensorInfo.parse("sensor 01", properties, 36.626906, 127.457722)!!
        assertEquals("sensor 01", site.id)
        assertEquals("sensor 01", site.name)
        assertEquals(OffsetDateTime.parse("2026-09-28T00:00:08+09:00"), site.recordStart)
        assertEquals(OffsetDateTime.parse("2026-10-04T23:59:39+09:00"), site.recordEnd)
        assertEquals(52020L, site.readings)
        assertEquals(100.0, site.tempOkPct!!, 0.0)
        assertEquals(76.7, site.co2OkPct!!, 0.0)
        assertEquals(
            SensorReading(9.7, OffsetDateTime.parse("2026-11-24T14:50:04+09:00"), true, 18.2, 8.5),
            site.reading,
        )
    }

    @Test fun missingOrNullPropertiesStayNull() {
        val site = SensorInfo.parse(null, mapOf("sensor" to "sensor 09", "team" to null, "start" to "not a date"), 1.0, 2.0)!!
        assertEquals("sensor 09", site.id)
        assertNull(site.reading)
        assertNull(site.recordStart)
        assertNull(site.readings)
        assertNull(SensorInfo.parse(null, emptyMap(), 1.0, 2.0))
        assertEquals("s7", SensorInfo.parse("s7", emptyMap(), 1.0, 2.0)!!.name)
    }

    @Test fun findsByIdThenName() {
        val a = SensorInfo.parse("sensor 01", properties, 0.0, 0.0)!!
        val b = SensorInfo.parse("x", mapOf("sensor" to "sensor 04"), 0.0, 0.0)!!
        assertEquals(a, SensorInfo.find(listOf(a, b), "sensor 01", null))
        assertEquals(b, SensorInfo.find(listOf(a, b), "nope", "sensor 04"))
        assertNull(SensorInfo.find(listOf(a, b), null, null))
    }

    @Test fun readingsArePlaceholdersWithoutAReading() {
        val rows = SensorInfo.readingRows(null)
        assertEquals(listOf("기온", "습도", "CO₂", "측정 시각"), rows.map { it.first })
        rows.forEach { assertEquals(SensorInfo.PLACEHOLDER, it.second) }
        assertNull(SensorInfo.readingNote(null))
    }

    @Test fun readingShowsTheEstimateAndWhenItWasMeasured() {
        val reading = SensorInfo.parse("sensor 01", properties, 0.0, 0.0)!!.reading
        assertEquals(listOf("추정 기온" to "9.7°C", "측정 시각" to "11/24 14:50"), SensorInfo.readingRows(reading))
        assertEquals(
            "센서 값 18.2°C에서 밤 오프셋 8.5°C를 뺀 추정치예요. 맑은 낮에는 1~2°C 높게 나올 수 있어요.",
            SensorInfo.readingNote(reading),
        )
        // A stale value says so; a missing time or raw value still shows the estimate.
        val stale = SensorReading(tempC = 9.66, measuredAt = OffsetDateTime.parse("2026-11-24T05:00:00Z"), fresh = false)
        assertEquals(listOf("9.7°C", "11/24 14:00 (지난 값)"), SensorInfo.readingRows(stale).map { it.second })
        assertEquals(listOf("9.0°C", "—"), SensorInfo.readingRows(SensorReading(9.0)).map { it.second })
        assertEquals("센서 값을 보정한 추정치예요. 맑은 낮에는 1~2°C 높게 나올 수 있어요.", SensorInfo.readingNote(SensorReading(9.0)))
    }

    @Test fun readingIsParsedDefensively() {
        assertNull(SensorInfo.parseReading(null))
        assertNull(SensorInfo.parseReading("9.7"))
        assertNull(SensorInfo.parseReading(mapOf("temp_c" to null, "temp_raw_c" to 18.2)))
        assertNull(SensorInfo.parseReading(mapOf("temp_c" to "9.7")))
        assertNull(SensorInfo.parseReading(mapOf("temp_c" to Double.NaN)))
        val odd = SensorInfo.parseReading(mapOf("temp_c" to 10, "measured_at" to "yesterday", "fresh" to "yes", "offset_c" to null))!!
        assertEquals(SensorReading(10.0, null, true, null, null), odd)
    }

    @Test fun siteRowsShowOnlyWhatIsKnown() {
        val full = SensorInfo.siteRows(SensorInfo.parse("sensor 01", properties, 36.626906, 127.457722)!!)
        assertEquals(
            listOf(
                "센서 ID" to "sensor 01",
                "위치" to "36.62691, 127.45772",
                "기록 기간" to "09/28 ~ 10/04",
                "기록 수" to "52,020건",
                "기온 정상 비율" to "100%",
                "CO₂ 정상 비율" to "76.7%",
            ),
            full,
        )
        val bare = SensorInfo.siteRows(SensorSite("s1", "s1", 1.0, 2.0))
        assertEquals(listOf("센서 ID", "위치"), bare.map { it.first })
    }

    @Test fun teamIsNeverShown() {
        val rows = SensorInfo.siteRows(SensorInfo.parse("sensor 01", properties, 0.0, 0.0)!!) +
            SensorInfo.readingRows(SensorInfo.parse("sensor 01", properties, 0.0, 0.0)!!.reading)
        val text = rows.joinToString { "${it.first} ${it.second}" }
        assertFalse(text, Regex("팀|[Tt]eam").containsMatchIn(text))
    }

    @Test
    fun sensorTabLine() {
        assertEquals("최근 값 없음", SensorInfo.listLine(SensorSite("s1", "s1", 1.0, 2.0)))
        val site = SensorSite("s1", "s1", 1.0, 2.0, reading = SensorReading(9.66, OffsetDateTime.parse("2026-11-24T05:00:00Z"), fresh = false))
        assertEquals("추정 9.7°C · 11/24 14:00 (지난 값)", SensorInfo.listLine(site))
    }

    @Test fun liveValueWinsInTheListAndSheet() {
        val now = java.time.LocalDateTime.of(2026, 12, 4, 12, 20)
        val fresh = LiveSensor("sensor 01", 1.0, 2.0, 15, 400, now.minusMinutes(3), fresh = true, mode = "direct")
        val site = SensorInfo.parse("sensor 01", properties, 36.6, 127.4)!!.copy(live = fresh)
        assertEquals("15° · CO₂ 400 · 3분 전", SensorInfo.listLine(site, now))
        assertEquals(listOf("기온" to "15°", "CO₂" to "400 ppm", "측정 시각" to "3분 전"), SensorInfo.liveRows(fresh, now))
        assertFalse(SensorInfo.isStale(site))

        val old = fresh.copy(fresh = false, time = java.time.LocalDateTime.of(2026, 11, 11, 11, 23))
        val staleSite = site.copy(live = old)
        assertEquals("15° · CO₂ 400 · 11/11 11:23 (지난 값)", SensorInfo.listLine(staleSite, now))
        assertEquals("11/11 11:23 (지난 값)", SensorInfo.liveRows(old, now).last().second)
        assertEquals(true, SensorInfo.isStale(staleSite))
        assertFalse(SensorInfo.isStale(site.copy(live = null)))
    }
}
