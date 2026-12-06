package kr.ac.cbnu.campusshade.friends

import android.app.Activity
import kr.ac.cbnu.campusshade.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/**
 * /api/friends calls with the account's token in the Authorization header
 * (never in the URL). Made only after the user opts in; answers come back on
 * the UI thread as (HTTP status or null without one, parsed body or null).
 */
class FriendApi(private val activity: Activity) {
    private val client = OkHttpClient()
    private val calls = mutableSetOf<Call>()

    fun request(
        method: String,
        path: String,
        token: String?,
        body: String? = null,
        done: (Int?, JSONObject?) -> Unit,
    ) {
        val requestBody = body?.toRequestBody(JSON) ?: if (method == "GET" || method == "DELETE") null else "".toRequestBody(JSON)
        val builder = Request.Builder().url(BuildConfig.API_BASE_URL + path).method(method, requestBody)
        if (token != null) builder.header("Authorization", "Bearer $token")
        val call = client.newCall(builder.build())
        synchronized(calls) { calls += call }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                synchronized(calls) { calls -= call }
                if (!call.isCanceled()) activity.runOnUiThread { done(null, null) }
            }

            override fun onResponse(call: Call, response: Response) {
                synchronized(calls) { calls -= call }
                val parsed = response.use {
                    val text = it.body?.string().orEmpty()
                    it.code to (try { if (text.isBlank()) null else JSONObject(text) } catch (e: Exception) { null })
                }
                if (!call.isCanceled()) activity.runOnUiThread { done(parsed.first, parsed.second) }
            }
        })
    }

    fun cancelAll() {
        val pending = synchronized(calls) { calls.toList().also { calls.clear() } }
        pending.forEach { it.cancel() }
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()
    }
}
