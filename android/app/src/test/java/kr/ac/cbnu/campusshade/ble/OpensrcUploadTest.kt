package kr.ac.cbnu.campusshade.ble

import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The verified app's PostDataTest, against the Kotlin body. Nothing is sent. */
class OpensrcUploadTest {
    private val packet = SensorPacket.Opensrc("B8:27:EB:D3:40:06", "opensrc3", 29.35, 51.10, 1, 63, 483, 1790742407L)

    private fun body() = OpensrcUpload.body(packet, "test-key", "abcd-1234", -67, 36.629011, 127.457092)

    @Test fun buildsTheWeek8RequestBody() {
        val json = JSONObject(body().toString())
        assertEquals("test-key", json.getString("key"))
        assertEquals("opensrc3", json.getString("sensor"))
        assertEquals("B8:27:EB:D3:40:06", json.getString("mac"))
        assertEquals(29.35, json.getDouble("temp"), 0.001)
        assertEquals(51.10, json.getDouble("humidity"), 0.001)
        assertEquals(1, json.getInt("AQI"))
        assertEquals(63, json.getInt("TVOC"))
        assertEquals(483, json.getInt("eCO2"))
        assertEquals(1790742407L, json.getLong("timestamp"))
        assertEquals(36.629011, json.getDouble("lat"), 0.000001)
        assertEquals(127.457092, json.getDouble("lon"), 0.000001)
        assertEquals("abcd-1234", json.getString("sender"))
        assertTrue(json.get("rssi") is Number)
        assertTrue(body().toString().contains("\"rssi\":-67"))
        assertFalse(json.has("team"))
        assertFalse(json.has("raw"))
        assertFalse(json.has("rowId"))
        assertEquals("12 fields + rssi", 13, json.length())
    }

    @Test fun postsJsonToTheTeamUpload() {
        val request = OpensrcUpload.request(body())
        assertEquals("POST", request.method)
        assertEquals("http://203.255.81.72:10021/sensor/opensrc/upload/", request.url.toString())
        assertEquals("application/json; charset=utf-8", request.body!!.contentType().toString())
        val sent = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertEquals("opensrc3", JSONObject(sent).getString("sensor"))
    }

    /** PostDataTest.rejectsSamplesThatWouldNotCountForEvaluation (8주차 PDF 14쪽). */
    @Test fun refusesReadingsThatWouldNotCount() {
        assertNull(OpensrcUpload.invalidReason(-67, 36.6290, 127.4570))
        assertNull(OpensrcUpload.invalidReason(-100, 36.6290, 127.4570))
        assertNull(OpensrcUpload.invalidReason(0, 36.6290, 127.4570))
        assertNotNull(OpensrcUpload.invalidReason(null, 36.6290, 127.4570))
        assertNotNull(OpensrcUpload.invalidReason(-101, 36.6290, 127.4570))
        assertNotNull(OpensrcUpload.invalidReason(-127, 36.6290, 127.4570))
        assertNotNull(OpensrcUpload.invalidReason(-60, 0.0, 0.0))
        assertNotNull(OpensrcUpload.invalidReason(-60, Double.NaN, Double.NaN))
    }
}
