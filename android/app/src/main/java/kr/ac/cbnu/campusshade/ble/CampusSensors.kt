package kr.ac.cbnu.campusshade.ble

import java.util.Locale

/**
 * The five open-source sensors (API v2 부록 B; the team's verified collector app,
 * CampusSensors.java). Names can be missing from or differ in an advertisement,
 * so the MAC is checked first and the name second. Uploads always use opensrcN.
 */
object CampusSensors {
    data class Sensor(val name: String, val mac: String, val labName: String, val place: String)

    val OPENSRC = listOf(
        Sensor("opensrc1", "88:A2:9E:9B:5F:09", "sensor 07", "도서관 뒤편 (진로창업본부 입구)"),
        Sensor("opensrc2", "88:A2:9E:9B:5E:6A", "sensor 15", "사회과학대 입구"),
        Sensor("opensrc3", "B8:27:EB:D3:40:06", "sensor 31", "사회과학대 옆 이마트24 건너편"),
        Sensor("opensrc4", "D8:3A:DD:79:8F:80", "sensor 32", "테니스장 앞"),
        Sensor("opensrc5", "D8:3A:DD:C1:89:5B", "sensor 33", "테니스장 건너편"),
    )

    fun byMac(mac: String?): Sensor? {
        val m = mac?.trim() ?: return null
        return OPENSRC.firstOrNull { it.mac.equals(m, ignoreCase = true) }
    }

    /** "opensrc3", "OPENSRC3" and the pre-notice name "opensrc_team3" are the same sensor. */
    fun byName(name: String?): Sensor? {
        val n = name?.trim()?.lowercase(Locale.US)?.replace("opensrc_team", "opensrc") ?: return null
        return OPENSRC.firstOrNull { it.name == n }
    }

    /** MAC first, then name; null when the device is not one of the five. */
    fun identify(name: String?, mac: String?): Sensor? = byMac(mac) ?: byName(name)
}
