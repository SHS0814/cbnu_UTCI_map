package kr.ac.cbnu.campusshade.ble

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ScanHealthTest {
    private val min = 60_000L

    @Test fun freshScanHearingSensorsKeepsRunning() {
        assertNull(ScanHealth.restartReason(now = 10 * min, sessionStarted = 0, lastSensorSeen = 10 * min - 5_000))
    }

    @Test fun restartsAfter25Minutes() {
        assertNotNull(ScanHealth.restartReason(now = 25 * min, sessionStarted = 0, lastSensorSeen = 25 * min))
    }

    @Test fun restartsAfterASilentMinute() {
        assertNotNull(ScanHealth.restartReason(now = 3 * min, sessionStarted = 0, lastSensorSeen = 2 * min))
        assertNull(ScanHealth.restartReason(now = 3 * min, sessionStarted = 0, lastSensorSeen = 2 * min + 1))
    }

    @Test fun neverWithinTheFirstMinute() {
        assertNull(ScanHealth.restartReason(now = 59_000, sessionStarted = 0, lastSensorSeen = 0))
    }
}
