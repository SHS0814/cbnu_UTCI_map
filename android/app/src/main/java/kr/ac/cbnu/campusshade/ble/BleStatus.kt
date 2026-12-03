package kr.ac.cbnu.campusshade.ble

/** A snapshot of [BleCollector]'s state, handed to listeners on the main thread. */
data class BleStatus(
    val state: State = State.OFF,
    /** Lab sensors heard since collection was turned on ("sensor 05", ...). */
    val sensorsSeen: Set<String> = emptySet(),
    /** opensrc1..5 heard; the upload API excludes them, so they are never sent. */
    val opensrcSeen: Set<String> = emptySet(),
    /** Distinct (sensor, timestamp) readings queued for upload. */
    val readings: Int = 0,
    val uploadsOk: Int = 0,
    val uploadsFailed: Int = 0,
    val queued: Int = 0,
    /** Advertisements from a campus sensor whose payload was refused. */
    val rejected: Int = 0,
    val lastError: String? = null,
    /** Why the last refused payload was refused, with its bytes in hex. */
    val lastRejected: String? = null,
) {
    enum class State {
        /** Collection is turned off. */
        OFF,
        /** No Bluetooth LE on this phone. */
        UNSUPPORTED,
        /** BLUETOOTH_SCAN (12+) or ACCESS_FINE_LOCATION (11 and lower) not granted. */
        NEEDS_PERMISSION,
        BLUETOOTH_OFF,
        /** Android 11 and lower deliver no scan results while location services are off. */
        LOCATION_OFF,
        /** On, but the app is in the background, so not scanning. */
        PAUSED,
        SCANNING,
        /** The system refused to start the scan; see [lastError]. */
        SCAN_FAILED,
    }
}
