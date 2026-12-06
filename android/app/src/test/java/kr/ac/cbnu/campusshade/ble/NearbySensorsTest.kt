package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearbySensorsTest {
    private val lab = SensorPacket.Lab("AA:BB", "sensor 05", 23.42, 512, 1_000L)

    @Test
    fun valuesText() {
        assertEquals("23.4° · CO₂ 512 ppm", NearbySensors.heard(lab, -60, 0).values)
        val open = SensorPacket.Opensrc("CC:DD", "opensrc2", 21.0, 45.4, 1, 10, 400, 5L)
        assertEquals("21.0° · 습도 45% · eCO₂ 400 ppm", NearbySensors.heard(open, -70, 0).values)
    }

    @Test
    fun repeatsAreThrottled() {
        val first = NearbySensors.merge(emptyList(), NearbySensors.heard(lab, -60, 0))!!
        assertNull(NearbySensors.merge(first, NearbySensors.heard(lab, -61, 1_000)))
        assertNotNull(NearbySensors.merge(first, NearbySensors.heard(lab, -70, 1_000)))
        assertNotNull(NearbySensors.merge(first, NearbySensors.heard(lab, -60, NearbySensors.REFRESH_MS)))
        assertNotNull(NearbySensors.merge(first, NearbySensors.heard(lab.copy(timestamp = 1_001L), -60, 1_000)))
    }

    @Test
    fun newestFirstOneRowPerSensor() {
        val other = lab.copy(sensor = "sensor 06")
        var list = NearbySensors.merge(emptyList(), NearbySensors.heard(lab, -60, 0))!!
        list = NearbySensors.merge(list, NearbySensors.heard(other, -60, 10))!!
        list = NearbySensors.merge(list, NearbySensors.heard(lab.copy(timestamp = 2_000L), -60, 20))!!
        assertEquals(listOf("sensor 05", "sensor 06"), list.map { it.name })
    }

    @Test
    fun rowAndDetails() {
        val h = NearbySensors.heard(lab, -67, 0)
        assertEquals("sensor 05 · 23.4° · CO₂ 512 ppm · -67 dBm · 42초 전", BleStatusText.nearbyRow(h, 42_000))
        assertEquals("방금", BleStatusText.ago(1_000))
        assertEquals("5분 전", BleStatusText.ago(300_000))
        val details = BleStatusText.details(BleStatus(readings = 3, uploadsOk = 2, uploadsFailed = 1, lastError = "x"))
        assertTrue(details.any { it.contains("실패 1건") })
        assertEquals("최근 오류: x", details.last())
    }
}
