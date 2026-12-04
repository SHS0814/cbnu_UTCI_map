package kr.ac.cbnu.campusshade.ble

import android.app.Activity
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kr.ac.cbnu.campusshade.BuildConfig
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Collects the campus sensors' BLE broadcasts and uploads them to the course server:
 *
 * - lab sensors ("sensor #") → GET /sensor/sensing/ with mode=mobile (API v2 section 2);
 * - opensrc1~5 → POST /sensor/opensrc/upload/ with the team key and the phone's GPS
 *   position, as the verified collector app did, and only when OPENSRC_KEY is set
 *   at build time ([opensrcUploadConfigured]) and location permission is granted.
 *
 * It scans only while collection is on ([start]) and one of the app's
 * activities is in the foreground. Permissions are not requested here: call
 * [start] after they are granted (see [BleCollectToggle]); without them the
 * status reads NEEDS_PERMISSION. All methods and listeners run on the main thread.
 *
 *     val collector = BleCollector.get(context)
 *     collector.addListener { status -> ... }
 *     collector.start()   // or BleCollectToggle.turnOn() from a switch
 *     collector.stop()
 */
class BleCollector private constructor(context: Context) {
    companion object {
        private const val PREFS = "ble_collect"
        private const val KEY_SENDER = "sender_uuid"
        private const val TICK_MS = 3_000L
        /** The verified app stopped sending after this many refusals in a row: a bad key. */
        private const val MAX_OPENSRC_REJECTS = 5

        /** True when the build has a team key for the opensrc upload. */
        val opensrcUploadConfigured: Boolean get() = BuildConfig.OPENSRC_KEY.isNotBlank()

        @Volatile private var instance: BleCollector? = null

        fun get(context: Context): BleCollector =
            instance ?: synchronized(this) {
                instance ?: BleCollector(context.applicationContext).also { instance = it }
            }

        /**
         * A random UUID made once per install, used as the upload's sender.
         * Never the device's own ID (ANDROID_ID) or MAC address.
         */
        fun senderId(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString(KEY_SENDER, null)?.let { return it }
            val fresh = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_SENDER, fresh).apply()
            return fresh
        }
    }

    private data class UploadKey(val api: UploadResponse.Api, val sensor: String, val timestamp: Long)

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<(BleStatus) -> Unit>()
    private val sender = senderId(app)
    private val deduper = Deduper()
    private val location = PhoneLocation(app)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
    private val queue = UploadQueue(
        send = ::send,
        schedule = { delay, task -> main.postDelayed(task, delay) },
        onEvent = ::onUploadEvent,
    )
    private val adapter = (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    private val scanner = adapter?.let {
        BleScanner(it, onAdvert = ::onAdvert, onFailed = { code -> scanFailed("scan failed (code $code)") })
    }

    private var enabled = false
    private var scanFailedReason: String? = null
    private var scanSessionStarted = 0L
    private var lastSensorSeen = 0L
    private var opensrcRejectsInARow = 0

    var status = BleStatus()
        private set

    val isEnabled: Boolean get() = enabled

    // Foreground tracking without the lifecycle-process library. Until the first
    // stop we trust whoever built us: that is an activity on screen.
    private val startedActivities = mutableSetOf<Int>()
    private var sawStop = false
    private val foreground: Boolean get() = startedActivities.isNotEmpty() || !sawStop

    init {
        (app as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities += System.identityHashCode(activity)
                refresh()
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities -= System.identityHashCode(activity)
                sawStop = true
                refresh()
            }

            override fun onActivityResumed(activity: Activity) = refresh()
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun addListener(listener: (BleStatus) -> Unit) {
        listeners += listener
        listener(status)
    }

    fun removeListener(listener: (BleStatus) -> Unit) {
        listeners -= listener
    }

    /** Turn collection on. Scans as soon as permission, Bluetooth and the foreground allow. */
    fun start() {
        scanFailedReason = null
        if (enabled) return refresh()
        enabled = true
        opensrcRejectsInARow = 0
        status = BleStatus(opensrcUpload = opensrcUploadState())
        deduper.clear()
        refresh()
    }

    /** Turn collection off. Readings already queued still get sent. */
    fun stop() {
        enabled = false
        refresh()
    }

    /** Re-check permission, Bluetooth and the foreground, and scan accordingly. */
    fun refresh() {
        main.removeCallbacks(tick)
        if (enabled && foreground) main.postDelayed(tick, TICK_MS)
        var state = desiredState()
        if (state == BleStatus.State.SCANNING) state = startScan() else scanner?.stop()
        if (state == BleStatus.State.SCANNING && opensrcUploadConfigured) location.start() else location.stop()
        update { it.copy(state = state, opensrcUpload = opensrcUploadState()) }
    }

    // While on, poll for Bluetooth or location being switched: listening for
    // that would need BLUETOOTH_CONNECT, which nothing else here needs.
    private val tick = Runnable { refresh() }

    private fun desiredState(): BleStatus.State = when {
        !enabled -> BleStatus.State.OFF
        scanner == null || !app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ->
            BleStatus.State.UNSUPPORTED
        BlePermissions.missing(app).isNotEmpty() -> BleStatus.State.NEEDS_PERMISSION
        adapter?.isEnabled != true -> BleStatus.State.BLUETOOTH_OFF
        BlePermissions.locationServicesNeededButOff(app) -> BleStatus.State.LOCATION_OFF
        !foreground -> BleStatus.State.PAUSED
        scanFailedReason != null -> BleStatus.State.SCAN_FAILED
        else -> BleStatus.State.SCANNING
    }

    private fun opensrcUploadState(): BleStatus.OpensrcUpload = when {
        !opensrcUploadConfigured -> BleStatus.OpensrcUpload.NO_KEY
        opensrcRejectsInARow >= MAX_OPENSRC_REJECTS -> BleStatus.OpensrcUpload.STOPPED_REJECTED
        !location.hasPermission() -> BleStatus.OpensrcUpload.NO_LOCATION_PERMISSION
        else -> BleStatus.OpensrcUpload.ON
    }

    private fun startScan(): BleStatus.State {
        return try {
            val now = SystemClock.elapsedRealtime()
            val s = scanner!!
            if (!s.isRunning) {
                if (!s.start()) return BleStatus.State.BLUETOOTH_OFF
                scanSessionStarted = now
                lastSensorSeen = now
            } else if (ScanHealth.restartReason(now, scanSessionStarted, lastSensorSeen) != null) {
                if (!s.restart()) return BleStatus.State.BLUETOOTH_OFF
                scanSessionStarted = now
                lastSensorSeen = now
                update { st -> st.copy(scanRestarts = st.scanRestarts + 1) }
            }
            BleStatus.State.SCANNING
        } catch (e: SecurityException) {
            scanFailed("no permission to scan: ${e.message}")
        } catch (e: IllegalStateException) {
            scanFailed("Bluetooth not ready: ${e.message}")
        }
    }

    private fun scanFailed(reason: String): BleStatus.State {
        scanFailedReason = reason
        scanner?.stop()
        update { it.copy(state = BleStatus.State.SCAN_FAILED, lastError = reason) }
        return BleStatus.State.SCAN_FAILED
    }

    private fun onAdvert(localName: String?, mac: String, data: ByteArray?, rssi: Int) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { onAdvert(localName, mac, data, rssi) }
            return
        }
        if (!enabled) return
        val result = SensorPackets.parse(localName, mac, data, System.currentTimeMillis() / 1000)
        if (result != ParseResult.NotASensor) lastSensorSeen = SystemClock.elapsedRealtime()
        when (result) {
            ParseResult.NotASensor -> Unit
            is ParseResult.Rejected -> update { it.copy(rejected = it.rejected + 1, lastRejected = result.reason) }
            is ParseResult.Ok -> {
                val packet = result.packet
                NearbySensors.merge(status.nearby, NearbySensors.heard(packet, rssi, System.currentTimeMillis()))
                    ?.let { nearby -> update { it.copy(nearby = nearby) } }
                when (packet) {
                    is SensorPacket.Lab -> onLab(packet, rssi)
                    is SensorPacket.Opensrc -> onOpensrc(packet, rssi)
                }
            }
        }
    }

    private fun onLab(packet: SensorPacket.Lab, rssi: Int) {
        val fresh = deduper.firstTime(packet.sensor, packet.timestamp)
        if (fresh) {
            val request = Request.Builder().url(SensingUrl.build(packet, sender, rssi))
                .tag(UploadResponse.Api::class.java, UploadResponse.Api.SENSING).build()
            queue.offer(UploadKey(UploadResponse.Api.SENSING, packet.sensor, packet.timestamp), request)
        }
        if (fresh || packet.sensor !in status.sensorsSeen) {
            update {
                it.copy(
                    sensorsSeen = it.sensorsSeen + packet.sensor,
                    readings = it.readings + if (fresh) 1 else 0,
                    queued = queue.size,
                )
            }
        }
    }

    private fun onOpensrc(packet: SensorPacket.Opensrc, rssi: Int) {
        if (packet.name !in status.opensrcSeen) update { it.copy(opensrcSeen = it.opensrcSeen + packet.name) }
        if (opensrcUploadState() != BleStatus.OpensrcUpload.ON) return
        // Same reading from the same sensor goes once; one without a GPS fix waits
        // for a later advertisement of it instead of being marked as taken.
        val dedupeKey = "${packet.name}@opensrc"
        if (deduper.contains(dedupeKey, packet.timestamp)) return
        val fix = location.current()
        val lat = fix?.latitude ?: Double.NaN
        val lon = fix?.longitude ?: Double.NaN
        OpensrcUpload.invalidReason(rssi, lat, lon)?.let { reason ->
            update { it.copy(opensrcSkipped = it.opensrcSkipped + 1, lastSkipped = "${packet.name}: $reason") }
            return
        }
        deduper.firstTime(dedupeKey, packet.timestamp)
        val body = OpensrcUpload.body(packet, BuildConfig.OPENSRC_KEY, sender, rssi, lat, lon)
        val request = OpensrcUpload.request(body).newBuilder()
            .tag(UploadResponse.Api::class.java, UploadResponse.Api.OPENSRC).build()
        queue.offer(UploadKey(UploadResponse.Api.OPENSRC, packet.name, packet.timestamp), request)
        update { it.copy(readings = it.readings + 1, queued = queue.size) }
    }

    private fun onUploadEvent(event: UploadQueue.Event) {
        val opensrc = (event.key as? UploadKey)?.api == UploadResponse.Api.OPENSRC
        when (event) {
            is UploadQueue.Event.Sent -> {
                if (opensrc) opensrcRejectsInARow = 0
                update {
                    it.copy(
                        uploadsOk = it.uploadsOk + 1,
                        opensrcUploadsOk = it.opensrcUploadsOk + if (opensrc) 1 else 0,
                        queued = queue.size,
                    )
                }
            }
            is UploadQueue.Event.Dropped -> {
                if (opensrc && event.reason.startsWith("HTTP 4")) opensrcRejectsInARow++
                update {
                    it.copy(
                        uploadsFailed = it.uploadsFailed + 1,
                        queued = queue.size,
                        lastError = event.reason,
                        opensrcUpload = opensrcUploadState(),
                    )
                }
            }
        }
    }

    private fun send(request: Request, done: (SendOutcome) -> Unit) {
        val api = request.tag(UploadResponse.Api::class.java) ?: UploadResponse.Api.SENSING
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { done(SendOutcome.Retry(e.localizedMessage ?: e.javaClass.simpleName)) }
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = response.use {
                    val body = try {
                        it.body?.string().orEmpty()
                    } catch (e: IOException) {
                        return@use SendOutcome.Retry(e.localizedMessage ?: "body read failed")
                    }
                    UploadResponse.outcome(api, it.code, body)
                }
                main.post { done(outcome) }
            }
        })
    }

    private fun update(change: (BleStatus) -> BleStatus) {
        val next = change(status)
        if (next == status) return
        status = next
        listeners.toList().forEach { it(next) }
    }
}
