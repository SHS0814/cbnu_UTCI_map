package kr.ac.cbnu.campusshade.ble

import java.util.Locale

/** One campus sensor heard over BLE: its latest values, signal and when. */
data class HeardSensor(
    val name: String,
    /** "23.4° · CO₂ 512 ppm" */
    val values: String,
    val rssi: Int,
    /** Phone clock (ms) when last heard. */
    val heardAtMs: Long,
    /** The reading's own timestamp (s), to tell a new reading from a repeat. */
    val readingTimestamp: Long,
)

/**
 * The list of sensors heard nearby for the sensor screen. Pure Kotlin so it can
 * be unit tested. Repeats of the same reading only refresh the list every few
 * seconds, so listeners are not called for every advertisement.
 */
object NearbySensors {
    const val REFRESH_MS = 5_000L
    const val RSSI_STEP = 4

    fun heard(packet: SensorPacket, rssi: Int, nowMs: Long): HeardSensor = when (packet) {
        is SensorPacket.Lab -> HeardSensor(
            packet.sensor,
            String.format(Locale.ROOT, "%.1f° · CO₂ %d ppm", packet.tempC, packet.co2),
            rssi, nowMs, packet.timestamp,
        )
        is SensorPacket.Opensrc -> HeardSensor(
            packet.name,
            String.format(Locale.ROOT, "%.1f° · 습도 %.0f%% · eCO₂ %d ppm", packet.tempC, packet.humidity, packet.eco2),
            rssi, nowMs, packet.timestamp,
        )
    }

    /**
     * [list] with [heard] in it (newest first), or null when nothing worth
     * showing changed: the same reading, a similar signal and a recent refresh.
     */
    fun merge(list: List<HeardSensor>, heard: HeardSensor): List<HeardSensor>? {
        val old = list.firstOrNull { it.name == heard.name }
        if (old != null && old.readingTimestamp == heard.readingTimestamp &&
            heard.heardAtMs - old.heardAtMs < REFRESH_MS && kotlin.math.abs(old.rssi - heard.rssi) < RSSI_STEP
        ) return null
        return listOf(heard) + list.filterNot { it.name == heard.name }
    }
}
