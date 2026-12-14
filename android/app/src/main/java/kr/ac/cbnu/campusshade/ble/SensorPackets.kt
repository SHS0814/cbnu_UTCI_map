package kr.ac.cbnu.campusshade.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * One reading taken from a campus sensor's BLE advertisement
 * (service data under UUID 0x181A, 센서 공용 API v2 section 3).
 */
sealed interface SensorPacket {
    val mac: String
    val timestamp: Long

    /**
     * A lab sensor, local name "sensor #" (1..34 without 7, 15, 31, 32, 33).
     * [sensor] is the server's spelling, "sensor 05".
     */
    data class Lab(
        override val mac: String,
        val sensor: String,
        val tempC: Double,
        val co2: Int,
        override val timestamp: Long,
    ) : SensorPacket

    /**
     * An open-source sensor opensrc1..5, known by MAC or name ([CampusSensors]).
     * Section 2's GET upload excludes these five; they go to the team upload
     * POST /sensor/opensrc/upload/ instead ([OpensrcUpload]).
     */
    data class Opensrc(
        override val mac: String,
        val name: String,
        val tempC: Double,
        val humidity: Double,
        val aqi: Int,
        val tvoc: Int,
        val eco2: Int,
        override val timestamp: Long,
    ) : SensorPacket
}

sealed interface ParseResult {
    data class Ok(val packet: SensorPacket) : ParseResult

    /** A campus sensor's name, but the payload is not one we trust. */
    data class Rejected(val reason: String) : ParseResult

    /** Not a campus sensor at all (some other 0x181A device). */
    data object NotASensor : ParseResult
}

/**
 * Pure parser for the 0x181A service data of the campus sensors.
 *
 * Lab sensors ("sensor #"): 8 bytes = temperature (2) + co2 (2) + timestamp (4),
 * or 4 bytes = temperature (2) + co2 (2) with no timestamp; on campus sensor 04
 * sends the 4-byte form (84049705 = 11.56 °C, 1431 ppm), which is then stamped
 * with the phone's time.
 * The API document gives only the field sizes. We read them like every other
 * packet in this course: little-endian, temperature as int16 × 100 (°C), co2 as
 * uint16 ppm, timestamp as uint32 unix seconds. Anything outside physical
 * ranges, or with a timestamp that is not near now, is rejected so a wrong
 * guess never reaches the server. This must be checked on campus (see README).
 *
 * Open-source sensors (opensrc1..5): the 13-byte "<hHBHHI" format of the team's
 * Raspberry Pi code (pi/team9_sensor/packet.py) and the verified collector app's
 * SensorPacket.java; bytes after 13 (an HMAC tag on some firmware) are ignored,
 * and the Pi's "no data" marker (0x7FFF, 0xFFFF) is rejected.
 */
object SensorPackets {
    const val LAB_LENGTH = 8
    const val LAB_SHORT_LENGTH = 4
    const val OPENSRC_LENGTH = 13

    /** Lab sensor numbers 1..34; these five are the open-source sensors' slots. */
    private val OPENSRC_SLOTS = setOf(7, 15, 31, 32, 33)
    private val LAB_NAME = Regex("""^sensor\s*0*(\d{1,2})$""", RegexOption.IGNORE_CASE)

    const val NO_DATA_TEMP_RAW: Short = 0x7FFF
    const val NO_DATA_HUMIDITY_RAW = 0xFFFF

    const val MIN_TEMP_C = -40.0
    const val MAX_TEMP_C = 60.0
    const val MAX_CO2_PPM = 10_000

    /** A packet may be this old (the sensor's clock, or a backlog) and still be sent. */
    const val MAX_AGE_SEC = 24L * 3600
    /** Sensor clocks may run a little ahead of the phone's. */
    const val MAX_AHEAD_SEC = 10L * 60

    /**
     * Normalise a lab sensor's local name to "sensor NN", or null when the name
     * is not one of the lab sensors.
     */
    fun labSensorName(localName: String?): String? {
        val number = LAB_NAME.matchEntire(localName?.trim() ?: return null)
            ?.groupValues?.get(1)?.toInt() ?: return null
        if (number !in 1..34 || number in OPENSRC_SLOTS) return null
        return String.format(Locale.US, "sensor %02d", number)
    }

    /**
     * Classify and parse one advertisement. Like the verified collector app, an
     * open-source sensor is recognised by MAC first and by name second; lab
     * sensors have no published MAC list, so they are recognised by name.
     */
    fun parse(localName: String?, mac: String, data: ByteArray?, nowSec: Long): ParseResult {
        val name = localName?.trim().orEmpty()
        CampusSensors.identify(name, mac)?.let { return parseOpensrc(it.name, mac, data) }
        labSensorName(name)?.let { return parseLab(it, mac, data, nowSec) }
        return ParseResult.NotASensor
    }

    private fun parseLab(sensor: String, mac: String, data: ByteArray?, nowSec: Long): ParseResult {
        if (data == null) return ParseResult.Rejected("$sensor: no 0x181A service data")
        if (data.size != LAB_LENGTH && data.size != LAB_SHORT_LENGTH) {
            return ParseResult.Rejected(
                "$sensor: ${data.size} bytes, expected $LAB_LENGTH or $LAB_SHORT_LENGTH (${hex(data)})",
            )
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val temp = buf.short / 100.0
        val co2 = buf.short.toInt() and 0xFFFF
        val ts = if (data.size == LAB_LENGTH) buf.int.toLong() and 0xFFFFFFFFL else nowSec
        if (temp < MIN_TEMP_C || temp > MAX_TEMP_C) {
            return ParseResult.Rejected("$sensor: temperature $temp out of range (${hex(data)})")
        }
        if (co2 > MAX_CO2_PPM) return ParseResult.Rejected("$sensor: co2 $co2 out of range (${hex(data)})")
        if (ts < nowSec - MAX_AGE_SEC || ts > nowSec + MAX_AHEAD_SEC) {
            return ParseResult.Rejected("$sensor: timestamp $ts not near now $nowSec (${hex(data)})")
        }
        return ParseResult.Ok(SensorPacket.Lab(mac, sensor, temp, co2, ts))
    }

    private fun parseOpensrc(name: String, mac: String, data: ByteArray?): ParseResult {
        if (data == null || data.size < OPENSRC_LENGTH) {
            return ParseResult.Rejected("$name: ${data?.size ?: 0} bytes, expected at least $OPENSRC_LENGTH")
        }
        val buf = ByteBuffer.wrap(data, 0, OPENSRC_LENGTH).order(ByteOrder.LITTLE_ENDIAN)
        val tempRaw = buf.short
        val humidityRaw = buf.short.toInt() and 0xFFFF
        val aqi = buf.get().toInt() and 0xFF
        val tvoc = buf.short.toInt() and 0xFFFF
        val eco2 = buf.short.toInt() and 0xFFFF
        val ts = buf.int.toLong() and 0xFFFFFFFFL
        if (tempRaw == NO_DATA_TEMP_RAW && humidityRaw == NO_DATA_HUMIDITY_RAW) {
            return ParseResult.Rejected("$name: no-data marker")
        }
        return ParseResult.Ok(
            SensorPacket.Opensrc(mac, name, tempRaw / 100.0, humidityRaw / 100.0, aqi, tvoc, eco2, ts),
        )
    }

    fun hex(data: ByteArray): String = data.joinToString("") { String.format(Locale.US, "%02X", it) }
}
