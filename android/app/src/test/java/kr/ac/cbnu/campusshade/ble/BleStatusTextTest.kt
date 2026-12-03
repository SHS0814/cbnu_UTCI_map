package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class BleStatusTextTest {
    private val on = BleStatus(opensrcUpload = BleStatus.OpensrcUpload.ON)

    @Test fun offExplainsWhatTurningOnDoes() {
        assertEquals("켜면 앱을 열어 둔 동안 주변 캠퍼스 센서 값을 받아 서버에 올려요.", BleStatusText.describe(BleStatus()))
    }

    @Test fun scanningCountsSensorsAndUploads() {
        val status = on.copy(
            state = BleStatus.State.SCANNING,
            sensorsSeen = setOf("sensor 05", "sensor 06"),
            opensrcSeen = setOf("opensrc1"),
            uploadsOk = 12,
        )
        assertEquals("수집 중 · 센서 3개 · 업로드 12건", BleStatusText.describe(status))
        assertEquals(
            "수집 중 · 센서 3개 · 업로드 12건 · 대기 2건 · 실패 1건",
            BleStatusText.describe(status.copy(queued = 2, uploadsFailed = 1)),
        )
        assertEquals(
            "앱이 화면에 없어 잠시 멈췄어요 · 센서 3개 · 업로드 12건",
            BleStatusText.describe(status.copy(state = BleStatus.State.PAUSED)),
        )
    }

    @Test fun opensrcUploadProblemsGetALine() {
        val scanning = BleStatus(state = BleStatus.State.SCANNING)
        assertEquals("수집 중 · 센서 0개 · 업로드 0건\nopensrc 업로드는 팀 키 없음", BleStatusText.describe(scanning))
        assertEquals(
            "opensrc 업로드는 위치 권한 필요",
            BleStatusText.describe(scanning.copy(opensrcUpload = BleStatus.OpensrcUpload.NO_LOCATION_PERMISSION)).lines()[1],
        )
        assertEquals(
            "opensrc 업로드 중단 (서버가 키를 거절)",
            BleStatusText.describe(scanning.copy(opensrcUpload = BleStatus.OpensrcUpload.STOPPED_REJECTED)).lines()[1],
        )
    }

    @Test fun blockedStatesAndErrors() {
        assertEquals("블루투스가 꺼져 있어요", BleStatusText.describe(on.copy(state = BleStatus.State.BLUETOOTH_OFF)))
        assertEquals("블루투스 권한이 필요해요", BleStatusText.describe(on.copy(state = BleStatus.State.NEEDS_PERMISSION)))
        assertEquals("위치 서비스가 꺼져 있어요", BleStatusText.describe(on.copy(state = BleStatus.State.LOCATION_OFF)))
        assertEquals("이 기기는 블루투스 LE를 지원하지 않아요", BleStatusText.describe(on.copy(state = BleStatus.State.UNSUPPORTED)))
        assertEquals(
            "스캔 실패: scan failed (code 2)",
            BleStatusText.describe(on.copy(state = BleStatus.State.SCAN_FAILED, lastError = "scan failed (code 2)")),
        )
        assertEquals(
            "수집 중 · 센서 0개 · 업로드 0건\n최근 오류: HTTP 500",
            BleStatusText.describe(on.copy(state = BleStatus.State.SCANNING, lastError = "HTTP 500")),
        )
    }
}
