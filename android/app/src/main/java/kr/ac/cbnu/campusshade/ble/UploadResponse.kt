package kr.ac.cbnu.campusshade.ble

import org.json.JSONException
import org.json.JSONObject

/** Turns the server's answer into a [SendOutcome], for both upload APIs. */
object UploadResponse {
    enum class Api { SENSING, OPENSRC }

    /**
     * SENSING (API v2 section 2): 200 {"status":"success","message":"Data received","id":..},
     * 400 {"error":...}.
     * OPENSRC (5주차 응답 양식): 200 {"result":"Success","status":"ok"|"out_of_range",...};
     * a bad key or a missing field is HTTP 400 {"result":"Fail","message":...}.
     * out_of_range is stored by the server, so it counts as sent.
     */
    fun outcome(api: Api, code: Int, body: String): SendOutcome {
        val json = try {
            JSONObject(body)
        } catch (_: JSONException) {
            null
        }
        if (code == 429 || code >= 500) return SendOutcome.Retry("HTTP $code")
        if (code !in 200..299) return SendOutcome.Fail("HTTP $code: ${summary(json, body)}")
        val ok = when (api) {
            Api.SENSING -> json?.optString("status").equals("success", ignoreCase = true)
            Api.OPENSRC -> json?.optString("result").equals("Success", ignoreCase = true)
        }
        return if (ok) SendOutcome.Ok else SendOutcome.Fail("HTTP $code: ${summary(json, body)}")
    }

    private fun summary(json: JSONObject?, body: String): String {
        if (json == null) return body.take(200)
        return listOf("result", "status", "error", "message", "detail")
            .mapNotNull { k -> json.opt(k)?.takeIf { it != JSONObject.NULL }?.let { "$k=$it" } }
            .joinToString(" · ")
            .ifEmpty { body.take(200) }
    }
}
