package kr.ac.cbnu.campusshade.ble

import android.app.Activity
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Collects the campus sensors' BLE broadcasts and uploads the lab sensors'
 * readings to the course server as mode=mobile.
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

        @Volatile private var instance: BleCollector? = null

        fun get(context: Context): BleCollector =
            instance ?: synchronized(this) {
                instance ?: BleCollector(context.applicationContext).also { instance = it }
            }

        /**
         * A random UUID made once per install, used as the upload's sender.
         * Never the device's own ID or MAC address.
         */
        fun senderId(context: Context): String {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString(KEY_SENDER, null)?.let { return it }
            val fresh = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_SENDER, fresh).apply()
            return fresh
        }
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<(BleStatus) -> Unit>()
    private val sender = senderId(app)
    private val deduper = Deduper()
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
        status = BleStatus()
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
        update { it.copy(state = state) }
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

    private fun startScan(): BleStatus.State = try {
        if (scanner!!.start()) BleStatus.State.SCANNING else BleStatus.State.BLUETOOTH_OFF
    } catch (e: SecurityException) {
        scanFailed("no permission to scan: ${e.message}")
    } catch (e: IllegalStateException) {
        scanFailed("Bluetooth not ready: ${e.message}")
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
        when (val result = SensorPackets.parse(localName, mac, data, System.currentTimeMillis() / 1000)) {
            ParseResult.NotASensor -> Unit
            is ParseResult.Rejected -> update { it.copy(rejected = it.rejected + 1, lastRejected = result.reason) }
            is ParseResult.Ok -> when (val packet = result.packet) {
                is SensorPacket.Opensrc -> if (packet.name !in status.opensrcSeen) {
                    update { it.copy(opensrcSeen = it.opensrcSeen + packet.name) }
                }
                is SensorPacket.Lab -> {
                    val fresh = deduper.firstTime(packet.sensor, packet.timestamp)
                    if (fresh) queue.offer(packet.sensor to packet.timestamp, SensingUrl.build(packet, sender, rssi))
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
            }
        }
    }

    private fun onUploadEvent(event: UploadQueue.Event) {
        when (event) {
            is UploadQueue.Event.Sent -> update { it.copy(uploadsOk = it.uploadsOk + 1, queued = queue.size) }
            is UploadQueue.Event.Dropped -> update {
                it.copy(uploadsFailed = it.uploadsFailed + 1, queued = queue.size, lastError = event.reason)
            }
        }
    }

    private fun send(url: HttpUrl, done: (SendOutcome) -> Unit) {
        http.newCall(Request.Builder().url(url).build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { done(SendOutcome.Retry(e.localizedMessage ?: e.javaClass.simpleName)) }
            }

            override fun onResponse(call: Call, response: Response) {
                val outcome = response.use {
                    when {
                        it.isSuccessful -> SendOutcome.Ok
                        it.code == 429 || it.code >= 500 -> SendOutcome.Retry("HTTP ${it.code}")
                        else -> SendOutcome.Fail("HTTP ${it.code}: ${it.body?.string().orEmpty().take(200)}")
                    }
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
