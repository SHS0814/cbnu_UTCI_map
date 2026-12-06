package kr.ac.cbnu.campusshade.timetable

import android.app.Activity
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The only place that talks to Everytime. It is an unofficial endpoint the share
 * page itself uses, so it may change; keep every detail of it here.
 *
 * The phone asks Everytime directly; the timetable never goes through our server.
 * Only the share identifier is sent, with a User-Agent: some clients' agents
 * (curl's) are answered 403 "abnormal access" (checked Dec 2026). No cookies,
 * Origin or Referer are needed, and nothing else is sent.
 */
class EverytimeClient(private val activity: Activity) {
    private val client = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    /** Fetches and parses the table for [identifier]; [onResult] runs on the UI thread. */
    fun fetch(identifier: String, onResult: (Everytime.Result) -> Unit): Call {
        val request = Request.Builder()
            .url(ENDPOINT)
            .header("User-Agent", USER_AGENT)
            .post(FormBody.Builder().add("identifier", identifier).add("friendInfo", "true").build())
            .build()
        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                activity.runOnUiThread { onResult(Everytime.Result.BadFormat(NETWORK_PREFIX + (e.localizedMessage ?: "연결 실패"))) }
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    when {
                        it.code == 403 -> Everytime.Result.BadFormat("에브리타임이 요청을 막았어요 (403)")
                        !it.isSuccessful -> Everytime.Result.BadFormat("서버 오류 ${it.code}")
                        else -> Everytime.parse(it.body?.string().orEmpty())
                    }
                }
                if (!call.isCanceled()) activity.runOnUiThread { onResult(result) }
            }
        })
        return call
    }

    companion object {
        const val NETWORK_PREFIX = "네트워크 오류: "
        private const val ENDPOINT = "https://api.everytime.kr/find/timetable/table/friend"
        private const val USER_AGENT = "Mozilla/5.0 (Linux; Android) CampusShade"
    }
}
