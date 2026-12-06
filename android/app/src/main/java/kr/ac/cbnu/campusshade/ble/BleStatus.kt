package kr.ac.cbnu.campusshade.ble

/** A snapshot of [BleCollector]'s state, handed to listeners on the main thread. */
data class BleStatus(
    val state: State = State.OFF,
    /** Lab sensors heard since collection was turned on ("sensor 05", ...). */
    val sensorsSeen: Set<String> = emptySet(),
    /** opensrc1..5 heard (by MAC or name). */
    val opensrcSeen: Set<String> = emptySet(),
    /** Whether opensrc readings are being uploaded (team POST API), and if not why. */
    val opensrcUpload: OpensrcUpload = OpensrcUpload.NO_KEY,
    /** Distinct (sensor, timestamp) readings queued for upload, both APIs. */
    val readings: Int = 0,
    val uploadsOk: Int = 0,
    /** Of [uploadsOk], how many went to the opensrc team upload. */
    val opensrcUploadsOk: Int = 0,
    /** opensrc advertisements not sent because the RSSI or the GPS fix was missing. */
    val opensrcSkipped: Int = 0,
    val lastSkipped: String? = null,
    /** Scan restarts after 25 minutes or a silent minute ([ScanHealth]). */
    val scanRestarts: Int = 0,
    val uploadsFailed: Int = 0,
    val queued: Int = 0,
    /** Advertisements from a campus sensor whose payload was refused. */
    val rejected: Int = 0,
    val lastError: String? = null,
    /** Why the last refused payload was refused, with its bytes in hex. */
    val lastRejected: String? = null,
    /** Campus sensors heard since collection was turned on, newest first ([NearbySensors]). */
    val nearby: List<HeardSensor> = emptyList(),
) {
    enum class OpensrcUpload {
        ON,
        /** Built without OPENSRC_KEY: opensrc readings are only counted. */
        NO_KEY,
        /** Needs ACCESS_FINE_LOCATION for the phone's GPS position. */
        NO_LOCATION_PERMISSION,
        /** The server refused 5 opensrc uploads in a row (usually a wrong key). */
        STOPPED_REJECTED,
    }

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
