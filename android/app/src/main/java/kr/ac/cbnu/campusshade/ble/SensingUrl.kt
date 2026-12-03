package kr.ac.cbnu.campusshade.ble

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Locale

/**
 * The course sensor server's upload URL (센서 공용 API v2 section 2):
 *
 *   GET http://203.255.81.72:10021/sensor/sensing/?mac=&sensor=&sender=&mode=mobile&temp=&co2=&time=&rssi=
 *
 * The path keeps its trailing slash (without it the server answers 301), and
 * nothing follows the last value (a trailing "/" would end up inside rssi).
 */
object SensingUrl {
    const val HOST = "203.255.81.72"
    const val ENDPOINT = "http://$HOST:10021/sensor/sensing/"

    fun build(packet: SensorPacket.Lab, sender: String, rssi: Int?, endpoint: String = ENDPOINT): HttpUrl {
        require(endpoint.endsWith("/")) { "endpoint must end with /" }
        return endpoint.toHttpUrl().newBuilder()
            .addQueryParameter("mac", packet.mac)
            .addQueryParameter("sensor", packet.sensor)
            .addQueryParameter("sender", sender)
            .addQueryParameter("mode", "mobile")
            .addQueryParameter("temp", String.format(Locale.US, "%.2f", packet.tempC))
            .addQueryParameter("co2", packet.co2.toString())
            .addQueryParameter("time", packet.timestamp.toString())
            .apply { if (rssi != null) addQueryParameter("rssi", rssi.toString()) }
            .build()
    }
}
