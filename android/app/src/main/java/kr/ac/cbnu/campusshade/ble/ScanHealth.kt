package kr.ac.cbnu.campusshade.ble

/**
 * When to restart a scan that may have gone quiet, as the verified collector
 * app does (BleScanService.checkScannerHealth): Android degrades scans older
 * than 30 minutes, so restart every 25; and restart when no campus sensor has
 * been heard for a minute. At most one restart a minute keeps clear of the
 * "5 scan starts per 30 s" limit.
 */
object ScanHealth {
    const val SESSION_MAX_MS = 25L * 60 * 1000
    const val SILENT_RESTART_MS = 60_000L

    /** Times are elapsed-realtime milliseconds. Returns the reason to restart, or null. */
    fun restartReason(now: Long, sessionStarted: Long, lastSensorSeen: Long): String? {
        val session = now - sessionStarted
        return when {
            session >= SESSION_MAX_MS -> "scan ${session / 60_000} min old"
            session >= SILENT_RESTART_MS && now - lastSensorSeen >= SILENT_RESTART_MS ->
                "no sensor packet for 1 min"
            else -> null
        }
    }
}
