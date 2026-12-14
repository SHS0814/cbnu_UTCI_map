package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorPacketsTest {
    private val mac = "D8:3A:DD:C1:89:79"
    private val t0 = 1790694000L // 2026-09-30 00:00 KST, the Pi tests' T0

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun ok(result: ParseResult): SensorPacket {
        assertTrue("expected Ok, got $result", result is ParseResult.Ok)
        return (result as ParseResult.Ok).packet
    }

    // --- lab sensors: temp int16 x100 + co2 uint16 + timestamp uint32, little-endian

    @Test fun parsesLabPacket() {
        // struct.pack("<hHI", 1347, 612, T0)
        val packet = ok(SensorPackets.parse("sensor 5", mac, bytes("4305640270d2bb6a"), t0 + 30))
        assertEquals(SensorPacket.Lab(mac, "sensor 05", 13.47, 612, t0), packet)
    }

    @Test fun parsesNegativeLabTemperature() {
        // struct.pack("<hHI", -523, 415, T0)
        val packet = ok(SensorPackets.parse("sensor 18", mac, bytes("f5fd9f0170d2bb6a"), t0)) as SensorPacket.Lab
        assertEquals(-5.23, packet.tempC, 1e-9)
        assertEquals(415, packet.co2)
    }

    @Test fun normalisesLabNames() {
        assertEquals("sensor 01", SensorPackets.labSensorName("sensor 1"))
        assertEquals("sensor 01", SensorPackets.labSensorName("sensor01"))
        assertEquals("sensor 01", SensorPackets.labSensorName("sensor1"))
        assertEquals("sensor 34", SensorPackets.labSensorName("Sensor 34"))
        assertNull(SensorPackets.labSensorName("sensor 0"))
        assertNull(SensorPackets.labSensorName("sensor 35"))
        assertNull(SensorPackets.labSensorName("sensor 100"))
        assertNull(SensorPackets.labSensorName("sensors 1"))
        assertNull(SensorPackets.labSensorName(null))
        // The open-source sensors' numbers are not lab sensors.
        for (n in listOf(7, 15, 31, 32, 33)) assertNull(SensorPackets.labSensorName("sensor $n"))
    }

    @Test fun rejectsLabPacketOfWrongLength() {
        val good = bytes("4305640270d2bb6a")
        assertTrue(SensorPackets.parse("sensor 5", mac, good.copyOf(7), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, good.copyOf(3), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, good.copyOf(5), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, good.copyOf(9), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, ByteArray(0), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, null, t0) is ParseResult.Rejected)
    }

    @Test fun parsesShortLabPacketWithPhoneTime() {
        // sensor 04 on campus: 84049705 = 0x0484 (11.56 °C), 0x0597 (1431 ppm), no timestamp
        val packet = ok(SensorPackets.parse("sensor 4", mac, bytes("84049705"), t0)) as SensorPacket.Lab
        assertEquals("sensor 04", packet.sensor)
        assertEquals(11.56, packet.tempC, 1e-9)
        assertEquals(1431, packet.co2)
        assertEquals(t0, packet.timestamp)
        // out-of-range values are still rejected in the short form
        assertTrue(SensorPackets.parse("sensor 4", mac, bytes("ff7f9705"), t0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 4", mac, bytes("8404ffff"), t0) is ParseResult.Rejected)
    }

    @Test fun rejectsImplausibleLabValues() {
        // temperature 0x7FFF / 100 = 327.67 °C
        assertTrue(SensorPackets.parse("sensor 5", mac, bytes("ff7f640270d2bb6a"), t0) is ParseResult.Rejected)
        // co2 0xFFFF
        assertTrue(SensorPackets.parse("sensor 5", mac, bytes("4305ffff70d2bb6a"), t0) is ParseResult.Rejected)
        // the same bytes read big-endian would be a timestamp nowhere near now
        assertTrue(SensorPackets.parse("sensor 5", mac, bytes("05430264 6abbd270".replace(" ", "")), t0) is ParseResult.Rejected)
    }

    @Test fun rejectsLabTimestampFarFromNow() {
        val packet = bytes("4305640270d2bb6a")
        assertTrue(SensorPackets.parse("sensor 5", mac, packet, t0 + SensorPackets.MAX_AGE_SEC + 1) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, packet, t0 - SensorPackets.MAX_AHEAD_SEC - 1) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("sensor 5", mac, packet, t0 + SensorPackets.MAX_AGE_SEC) is ParseResult.Ok)
    }

    @Test fun otherDevicesAreNotSensors() {
        assertEquals(ParseResult.NotASensor, SensorPackets.parse(null, mac, bytes("4305640270d2bb6a"), t0))
        assertEquals(ParseResult.NotASensor, SensorPackets.parse("Galaxy Buds", mac, bytes("4305640270d2bb6a"), t0))
        assertEquals(ParseResult.NotASensor, SensorPackets.parse("opensrc6", mac, ByteArray(13), t0))
    }

    // --- opensrc1..5: the Pi's 13-byte "<hHBHHI" (pi/team9_sensor/packet.py)

    /** The week-3 PDF example the earlier app's SensorPacketTest used. */
    private val pdfExample = bytes("cc0a3314010000" + "9001ab07586a")

    @Test fun parsesOpensrcPdfExample() {
        val packet = ok(SensorPackets.parse("opensrc1", mac, pdfExample, 0)) as SensorPacket.Opensrc
        assertEquals("opensrc1", packet.name)
        assertEquals(27.64, packet.tempC, 1e-9)
        assertEquals(51.71, packet.humidity, 1e-9)
        assertEquals(1, packet.aqi)
        assertEquals(0, packet.tvoc)
        assertEquals(400, packet.eco2)
        assertEquals(1784154027L, packet.timestamp)
    }

    @Test fun parsesPiBuildPayload() {
        // build_payload(sample(T0)) in pi/team9_sensor/tests/test_backlog.py
        val packet = ok(SensorPackets.parse("opensrc4", mac, bytes("c4098813011e009a0170d2bb6a"), 0))
        assertEquals(SensorPacket.Opensrc(mac, "opensrc4", 25.0, 50.0, 1, 30, 410, t0), packet)
    }

    @Test fun readsOnlyTheFirst13Bytes() {
        val tagged = pdfExample + byteArrayOf(0xA0.toByte(), 0xA1.toByte(), 0xA2.toByte())
        assertEquals(1784154027L, ok(SensorPackets.parse("opensrc2", mac, tagged, 0)).timestamp)
    }

    @Test fun rejectsPiNoDataMarker() {
        // build_no_data(T0)
        val marker = bytes("ff7fffff000000000070d2bb6a")
        assertTrue(SensorPackets.parse("opensrc4", mac, marker, 0) is ParseResult.Rejected)
    }

    /** Verified app's SensorPacketTest: an HMAC tag of 8 or 7 bytes after the 13 is ignored. */
    @Test fun ignoresEightAndSevenByteTags() {
        for (tagLength in listOf(8, 7)) {
            val tagged = pdfExample + ByteArray(tagLength) { (0xA0 + it).toByte() }
            val packet = ok(SensorPackets.parse("opensrc1", mac, tagged, 0)) as SensorPacket.Opensrc
            assertEquals(27.64, packet.tempC, 1e-9)
            assertEquals(400, packet.eco2)
            assertEquals(1784154027L, packet.timestamp)
        }
    }

    /** Verified app's PostDataTest RAW: 13 bytes really received from the team's Pi on 2026-09-30. */
    @Test fun parsesRealPiPacket() {
        val raw = bytes("770BF613013F00E301878FBC6A")
        val packet = ok(SensorPackets.parse("opensrc3", "B8:27:EB:D3:40:06", raw, 0))
        assertEquals(SensorPacket.Opensrc("B8:27:EB:D3:40:06", "opensrc3", 29.35, 51.10, 1, 63, 483, 1790742407L), packet)
    }

    @Test fun opensrcIsKnownByMacBeforeName() {
        val data = bytes("c4098813011e009a0170d2bb6a")
        // Its lab slot name, no name, or a lower-case MAC: still opensrc4 by MAC.
        assertEquals("opensrc4", (ok(SensorPackets.parse("sensor 32", "D8:3A:DD:79:8F:80", data, 0)) as SensorPacket.Opensrc).name)
        assertEquals("opensrc4", (ok(SensorPackets.parse(null, "d8:3a:dd:79:8f:80", data, 0)) as SensorPacket.Opensrc).name)
        assertEquals("opensrc1", (ok(SensorPackets.parse("unknown", "88:A2:9E:9B:5F:09", data, 0)) as SensorPacket.Opensrc).name)
        // An unknown MAC falls back to the name, including the pre-notice opensrc_teamN.
        assertEquals("opensrc2", (ok(SensorPackets.parse("opensrc_team2", "11:22:33:44:55:66", data, 0)) as SensorPacket.Opensrc).name)
        assertEquals("opensrc5", (ok(SensorPackets.parse("OPENSRC5", "11:22:33:44:55:66", data, 0)) as SensorPacket.Opensrc).name)
        // Our team's own Pi is not one of the campus sensors.
        assertEquals(ParseResult.NotASensor, SensorPackets.parse("Opensrc_team9", "B8:27:EB:2A:11:0F", data, 0))
    }

    @Test fun rejectsShortOpensrcPacket() {
        assertTrue(SensorPackets.parse("opensrc1", mac, pdfExample.copyOf(12), 0) is ParseResult.Rejected)
        assertTrue(SensorPackets.parse("opensrc1", mac, null, 0) is ParseResult.Rejected)
    }
}
