package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensingUrlTest {
    private val packet = SensorPacket.Lab("D8:3A:DD:C1:89:79", "sensor 01", 13.47, 612, 1790694000)
    private val sender = "3f2b6c1e-9a4d-4c1b-8f0e-2a7d5b9c1e44"

    @Test fun buildsTheExactUrl() {
        assertEquals(
            "http://203.255.81.72:10021/sensor/sensing/" +
                "?mac=D8%3A3A%3ADD%3AC1%3A89%3A79&sensor=sensor%2001&sender=$sender&mode=mobile" +
                "&temp=13.47&co2=612&time=1790694000&rssi=-71",
            SensingUrl.build(packet, sender, -71).toString(),
        )
    }

    @Test fun keepsTheSlashAfterSensingAndNoneAtTheEnd() {
        val url = SensingUrl.build(packet, sender, -71).toString()
        assertTrue(url.contains("/sensor/sensing/?"))
        assertFalse(url.endsWith("/"))
        assertTrue(url.endsWith("&rssi=-71"))
    }

    @Test fun encodesTheSpaceInTheSensorName() {
        val url = SensingUrl.build(packet, sender, -71)
        assertTrue(url.encodedQuery!!.contains("sensor=sensor%2001"))
        assertFalse(url.toString().contains(" "))
        assertEquals("sensor 01", url.queryParameter("sensor"))
        assertEquals("D8:3A:DD:C1:89:79", url.queryParameter("mac"))
    }

    @Test fun rssiIsOptionalAndThenTimeIsLast() {
        val url = SensingUrl.build(packet, sender, null).toString()
        assertFalse(url.contains("rssi"))
        assertTrue(url.endsWith("&time=1790694000"))
    }

    @Test fun temperatureUsesADotWhateverTheLocale() {
        val saved = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            val url = SensingUrl.build(packet.copy(tempC = -5.2), sender, null)
            assertEquals("-5.20", url.queryParameter("temp"))
        } finally {
            java.util.Locale.setDefault(saved)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesAnEndpointWithoutTheTrailingSlash() {
        SensingUrl.build(packet, sender, null, endpoint = "http://203.255.81.72:10021/sensor/sensing")
    }
}
