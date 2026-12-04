package kr.ac.cbnu.campusshade

import android.os.Handler
import android.os.Looper
import kr.ac.cbnu.campusshade.ble.SensingUrl
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches the course sensor server's GET /sensor/api/map from the phone (no key;
 * plain HTTP, allowed for that host in network_security_config.xml). The server
 * is only reachable from the campus network, so a short timeout. [onResult] runs
 * on the main thread with the parsed list, or null when the fetch failed.
 */
class LiveSensorClient(private val url: String = URL) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_S, TimeUnit.SECONDS)
        .build()
    private val main = Handler(Looper.getMainLooper())
    private var call: Call? = null

    val isFetching: Boolean get() = call != null

    /** Starts a fetch unless one is already running. */
    fun fetch(onResult: (List<LiveSensor>?) -> Unit) {
        if (call != null) return
        val request = Request.Builder().url(url).build()
        val started = client.newCall(request)
        call = started
        started.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { deliver(call, null) }

            override fun onResponse(call: Call, response: Response) {
                val parsed = response.use { if (it.isSuccessful) it.body?.string()?.let(LiveSensors::parse) else null }
                deliver(call, parsed)
            }

            private fun deliver(call: Call, result: List<LiveSensor>?) {
                main.post {
                    if (this@LiveSensorClient.call !== call) return@post
                    this@LiveSensorClient.call = null
                    onResult(result)
                }
            }
        })
    }

    fun cancel() {
        call?.cancel()
        call = null
    }

    companion object {
        const val URL = "http://${SensingUrl.HOST}:10021/sensor/api/map"
        private const val TIMEOUT_S = 5L
    }
}
