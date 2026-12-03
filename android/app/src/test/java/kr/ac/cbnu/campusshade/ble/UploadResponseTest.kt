package kr.ac.cbnu.campusshade.ble

import kr.ac.cbnu.campusshade.ble.UploadResponse.Api
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UploadResponseTest {
    // --- POST /sensor/opensrc/upload/ (the verified app's PostDataTest responses)

    @Test fun opensrcSuccess() {
        val body = """{"result":"Success","message":"Data received from Team3 successfully!",""" +
            """"received_data":{"team":"Team3","sensor":"team3sensor"},"status":"ok"}"""
        assertEquals(SendOutcome.Ok, UploadResponse.outcome(Api.OPENSRC, 200, body))
    }

    @Test fun opensrcOutOfRangeIsStoredSoItCountsAsSent() {
        val body = """{"result":"Success","message":"m","status":"out_of_range","detail":{"timestamp":"too old"}}"""
        assertEquals(SendOutcome.Ok, UploadResponse.outcome(Api.OPENSRC, 200, body))
    }

    /** The real server's key error (2026-09-30, HTTP 400). */
    @Test fun opensrcKeyErrorIsNotRetried() {
        val body = """{"result": "Fail", "message": "key가 올바르지 않습니다 (팀별로 발급된 key를 사용하세요)"}"""
        val outcome = UploadResponse.outcome(Api.OPENSRC, 400, body)
        assertTrue(outcome is SendOutcome.Fail)
        assertTrue((outcome as SendOutcome.Fail).message.startsWith("HTTP 400"))
        assertTrue(outcome.message.contains("key가 올바르지 않습니다"))
    }

    @Test fun opensrcFailWith200IsAFailure() {
        assertTrue(UploadResponse.outcome(Api.OPENSRC, 200, """{"result":"Fail"}""") is SendOutcome.Fail)
    }

    // --- GET /sensor/sensing/ (API v2 section 2)

    @Test fun sensingSuccess() {
        val body = """{"status": "success", "message": "Data received", "id": 123}"""
        assertEquals(SendOutcome.Ok, UploadResponse.outcome(Api.SENSING, 200, body))
    }

    @Test fun sensingBadRequestIsNotRetried() {
        val outcome = UploadResponse.outcome(Api.SENSING, 400, """{"error": "Invalid parameters"}""")
        assertTrue(outcome is SendOutcome.Fail)
        assertTrue((outcome as SendOutcome.Fail).message.contains("Invalid parameters"))
    }

    @Test fun serverTroubleIsRetried() {
        assertTrue(UploadResponse.outcome(Api.SENSING, 500, "<html>oops</html>") is SendOutcome.Retry)
        assertTrue(UploadResponse.outcome(Api.OPENSRC, 503, "") is SendOutcome.Retry)
        assertTrue(UploadResponse.outcome(Api.SENSING, 429, "") is SendOutcome.Retry)
    }

    @Test fun okWithoutJsonIsAFailure() {
        assertTrue(UploadResponse.outcome(Api.SENSING, 200, "<html></html>") is SendOutcome.Fail)
    }
}
