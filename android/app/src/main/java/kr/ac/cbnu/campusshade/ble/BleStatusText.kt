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

    /**
     * The counters the old debug screen showed, for the sensor screen's details:
     * readings, uploads, opensrc, skipped and refused packets, the last error.
     */
    fun details(status: BleStatus): List<String> = buildList {
        add("받은 값 ${status.readings}건 · 업로드 대기 ${status.queued}건")
        add("업로드 성공 ${status.uploadsOk}건 (opensrc ${status.opensrcUploadsOk}건) · 실패 ${status.uploadsFailed}건")
        if (status.opensrcSkipped > 0) add("opensrc 건너뜀 ${status.opensrcSkipped}건" + (status.lastSkipped?.let { " · $it" } ?: ""))
        if (status.rejected > 0) add("거절한 패킷 ${status.rejected}건" + (status.lastRejected?.let { " · $it" } ?: ""))
        if (status.scanRestarts > 0) add("스캔 다시 시작 ${status.scanRestarts}번")
        status.lastError?.let { add("최근 오류: $it") }
    }

    /** "sensor 05 · 23.4° · CO₂ 512 ppm · -67 dBm · 12초 전" */
    fun nearbyRow(sensor: HeardSensor, nowMs: Long): String =
        "${sensor.name} · ${sensor.values} · ${sensor.rssi} dBm · ${ago(nowMs - sensor.heardAtMs)}"

    /** 3 s → "방금", 42 s → "42초 전", 5 min → "5분 전", 2 h → "2시간 전". */
    fun ago(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return when {
            s < 5 -> "방금"
            s < 60 -> "${s}초 전"
            s < 3600 -> "${s / 60}분 전"
            else -> "${s / 3600}시간 전"
        }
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
