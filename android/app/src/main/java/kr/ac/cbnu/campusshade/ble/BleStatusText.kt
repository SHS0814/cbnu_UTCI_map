package kr.ac.cbnu.campusshade.ble

/**
 * The short status line under the settings menu's "폰으로 센서 수집" switch.
 * Pure Kotlin so it can be unit tested.
 */
object BleStatusText {
    fun describe(status: BleStatus): String {
        val main = when (status.state) {
            BleStatus.State.OFF -> return "켜면 앱을 열어 둔 동안 주변 캠퍼스 센서 값을 받아 서버에 올려요."
            BleStatus.State.UNSUPPORTED -> "이 기기는 블루투스 LE를 지원하지 않아요"
            BleStatus.State.NEEDS_PERMISSION -> "블루투스 권한이 필요해요"
            BleStatus.State.BLUETOOTH_OFF -> "블루투스가 꺼져 있어요"
            BleStatus.State.LOCATION_OFF -> "위치 서비스가 꺼져 있어요"
            BleStatus.State.PAUSED -> "앱이 화면에 없어 잠시 멈췄어요 · " + counts(status)
            BleStatus.State.SCANNING -> "수집 중 · " + counts(status)
            BleStatus.State.SCAN_FAILED -> "스캔 실패" + (status.lastError?.let { ": $it" } ?: "")
        }
        val lines = mutableListOf(main)
        when (status.opensrcUpload) {
            BleStatus.OpensrcUpload.ON -> Unit
            BleStatus.OpensrcUpload.NO_KEY -> lines += "opensrc 업로드는 팀 키 없음"
            BleStatus.OpensrcUpload.NO_LOCATION_PERMISSION -> lines += "opensrc 업로드는 위치 권한 필요"
            BleStatus.OpensrcUpload.STOPPED_REJECTED -> lines += "opensrc 업로드 중단 (서버가 키를 거절)"
        }
        if (status.state != BleStatus.State.SCAN_FAILED) status.lastError?.let { lines += "최근 오류: $it" }
        return lines.joinToString("\n")
    }

    private fun counts(status: BleStatus): String {
        val parts = mutableListOf(
            "센서 ${status.sensorsSeen.size + status.opensrcSeen.size}개",
            "업로드 ${status.uploadsOk}건",
        )
        if (status.queued > 0) parts += "대기 ${status.queued}건"
        if (status.uploadsFailed > 0) parts += "실패 ${status.uploadsFailed}건"
        return parts.joinToString(" · ")
    }
}
