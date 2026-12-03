package kr.ac.cbnu.campusshade.ble

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * The team upload for opensrc1~5, as the verified collector app sends it
 * (SensorUploader.java / PostData.java, 5·8주차 요청 양식):
 *
 *     POST http://203.255.81.72:10021/sensor/opensrc/upload/
 *     {"key","sensor","mac","temp","humidity","AQI","TVOC","eCO2","timestamp","lat","lon","sender","rssi"}
 *
 * The server tells teams apart by the key and stores the phone's GPS position
 * (API v2 section 4 lists these uploads with lat/lon "업로드한 휴대폰의 GPS 위치").
 * A reading without a GPS fix or with RSSI outside -100..0 does not count
 * (8주차 PDF 14쪽), so it is not sent.
 */
object OpensrcUpload {
    const val ENDPOINT = "http://${SensingUrl.HOST}:10021/sensor/opensrc/upload/"
    const val MIN_RSSI = -100
    const val MAX_RSSI = 0
    private val JSON = "application/json; charset=utf-8".toMediaType()

    /** Why this reading must not be sent, or null when it may (BacklogDb.invalidReason). */
    fun invalidReason(rssi: Int?, lat: Double, lon: Double): String? = when {
        rssi == null -> "RSSI 없음"
        rssi < MIN_RSSI || rssi > MAX_RSSI -> "RSSI 범위 밖($rssi)"
        !hasLocation(lat, lon) -> "GPS 위치 없음"
        else -> null
    }

    fun hasLocation(lat: Double, lon: Double): Boolean =
        !lat.isNaN() && !lon.isNaN() && Math.abs(lat) <= 90.0 && Math.abs(lon) <= 180.0 &&
            !(lat == 0.0 && lon == 0.0)

    /** The 13-field body; no team (the key decides it) and no raw/HMAC. */
    fun body(
        packet: SensorPacket.Opensrc,
        key: String,
        sender: String,
        rssi: Int,
        lat: Double,
        lon: Double,
    ): JSONObject = JSONObject()
        .put("key", key)
        .put("sensor", packet.name)
        .put("mac", packet.mac)
        .put("temp", packet.tempC)
        .put("humidity", packet.humidity)
        .put("AQI", packet.aqi)
        .put("TVOC", packet.tvoc)
        .put("eCO2", packet.eco2)
        .put("timestamp", packet.timestamp)
        .put("lat", lat)
        .put("lon", lon)
        .put("sender", sender)
        .put("rssi", rssi)

    fun request(body: JSONObject, endpoint: String = ENDPOINT): Request =
        Request.Builder().url(endpoint).post(body.toString().toRequestBody(JSON)).build()
}
