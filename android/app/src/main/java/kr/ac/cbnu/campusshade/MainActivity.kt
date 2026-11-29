package kr.ac.cbnu.campusshade

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.map.MapLayers
import kr.ac.cbnu.campusshade.ui.Legend
import kr.ac.cbnu.campusshade.ui.MapSettingsSheet
import okhttp3.Call
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The one screen. It keeps what has been chosen and asks the API; the map
 * layers (map/) draw the answers and the panels (ui/) show them and report
 * what the user picks.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var api: ApiClient
    private lateinit var mapSettings: MapSettingsSheet
    private lateinit var legend: Legend
    private var map: MapLibreMap? = null
    private var mapStyle: Style? = null
    private var layers: MapLayers? = null
    private var shadowCall: Call? = null
    private var microclimateCall: Call? = null
    private var is3d = true
    private var showHeatmap = true

    // Shadows and felt temperature are shown for today when the server keeps its
    // weather current (API허브), otherwise for the last fully observed day
    // (/api/weather/period), at the time of day now.
    private var dataDate: LocalDate = LocalDate.now(SEOUL_ZONE)
    private var selectedMinutes = currentMinutes()
    private var latestObservation: LocalDateTime? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 지도는 상태바·내비게이션바 아래까지 그리고, 밝은 지도 위라 바 아이콘은 어둡게 둔다.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        MapLibre.getInstance(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // 지도는 화면 끝까지 채우고, 떠 있는 컨트롤만 시스템 바와 화면 컷아웃을 피한다.
        ViewCompat.setOnApplyWindowInsetsListener(binding.overlay) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.mapView.onCreate(savedInstanceState)

        api = ApiClient(this) { binding.statusText.text = it }
        mapSettings = MapSettingsSheet(this)
        legend = Legend(binding.legend)
        configureControls()
        binding.mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.cameraPosition = CameraPosition.Builder()
                .target(CAMPUS_CENTER)
                .zoom(16.2)
                .tilt(MapStyle.TILT_3D)
                .build()
            // 나침반은 직접 그린 버튼을 쓰고, 저작권 표시는 아래 카드에 모아 둔다.
            mapLibreMap.uiSettings.isCompassEnabled = false
            mapLibreMap.uiSettings.isLogoEnabled = false
            mapLibreMap.uiSettings.isAttributionEnabled = false
            mapLibreMap.addOnCameraMoveListener { updateCompass() }
            mapLibreMap.addOnCameraIdleListener { updateCompass() }
            mapLibreMap.setStyle(Style.Builder().fromUri(MapStyle.BASE_STYLE_URL)) { style ->
                mapStyle = style
                layers = MapLayers(style)
                updateLayerMode()
                requestBuildings()
                requestDataDateThenRefresh()
            }
        }
    }

    private fun configureControls() {
        binding.mapSettingsButton.setOnClickListener { mapSettings.show() }
        mapSettings.on3dPicked = { if (it != is3d) toggleViewMode() }
        mapSettings.onHeatmapPicked = { if (it != showHeatmap) toggleLayerMode() }
        binding.compassButton.setOnClickListener {
            map?.animateCamera(CameraUpdateFactory.bearingTo(0.0), 400)
        }
        mapSettings.show3d(is3d)
        updateLayerMode()
    }

    private fun toggleViewMode() {
        is3d = !is3d
        val tilt = if (is3d) MapStyle.TILT_3D else 0.0
        map?.animateCamera(CameraUpdateFactory.tiltTo(tilt), 600)
        mapSettings.show3d(is3d)
    }

    // The heatmap already accounts for shade, so it replaces the shadow layer
    // instead of being drawn on top of it.
    private fun toggleLayerMode() {
        showHeatmap = !showHeatmap
        updateLayerMode()
        requestForSelectedTime()
    }

    private fun updateLayerMode() {
        mapSettings.showHeatmap(showHeatmap)
        legend.setVisible(showHeatmap)
        layers?.let {
            it.heatmap.setVisible(showHeatmap)
            it.shadows.setVisible(!showHeatmap)
        }
    }

    // 지도가 돌아간 만큼 바늘을 반대로 돌려 늘 북쪽을 가리키게 한다.
    private fun updateCompass() {
        val bearing = map?.cameraPosition?.bearing ?: 0.0
        binding.compassNeedle.rotation = -bearing.toFloat()
    }

    private fun requestBuildings() {
        api.fetchJson(api.url("api/buildings").build(), null) { root ->
            layers?.buildings?.show(root.toString())
        }
    }

    private fun requestDataDateThenRefresh() {
        api.fetchJson(
            api.url("api/weather/period").build(),
            null,
            onError = { requestForSelectedTime() },
        ) { root ->
            val latest = OffsetDateTime.parse(root.getString("latest_observation"))
                .atZoneSameInstant(SEOUL_ZONE).toLocalDateTime()
            latestObservation = latest
            val today = LocalDate.now(SEOUL_ZONE)
            dataDate = if (root.getBoolean("realtime") && latest.toLocalDate() == today) {
                today
            } else {
                LocalDate.parse(root.getString("latest_full_date"))
            }
            requestForSelectedTime()
        }
    }

    private fun requestForSelectedTime() {
        if (mapStyle == null) return
        if (showHeatmap) requestMicroclimate() else requestShadows()
    }

    private fun selectedDateTime(): String =
        dataDate.atTime(selectedMinutes / 60, selectedMinutes % 60)
            .atZone(SEOUL_ZONE)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun requestShadows() {
        microclimateCall?.cancel()
        binding.statusText.text = getString(R.string.loading_shadows)
        val url = api.url("api/shadows")
            .addQueryParameter("datetime", selectedDateTime())
            .addQueryParameter("lat", CAMPUS_CENTER.latitude.toString())
            .addQueryParameter("lon", CAMPUS_CENTER.longitude.toString())
            .build()
        shadowCall = api.fetchJson(url, shadowCall) { root ->
            layers?.shadows?.show(root.getJSONObject("shadows").toString())
            val altitude = root.getJSONObject("solar").getDouble("altitude")
            binding.statusText.text = getString(R.string.solar_altitude, altitude)
        }
    }

    private fun requestMicroclimate() {
        shadowCall?.cancel()
        binding.statusText.text = getString(R.string.loading_microclimate)
        val url = api.url("api/microclimate")
            .addQueryParameter("datetime", selectedDateTime())
            .build()
        microclimateCall = api.fetchJson(
            url,
            microclimateCall,
            onError = { code -> if (code == 404) showNotObservedYet() },
            parse = UtciHeatmap::fromResponse,
        ) { root, heatmap ->
            if (layers?.heatmap?.show(heatmap) == true) updateLayerMode()
            val weather = root.getJSONObject("weather")
            val observedAt = OffsetDateTime.parse(weather.getString("observed_at"))
                .atZoneSameInstant(SEOUL_ZONE).toLocalDateTime()
            val summary = root.getJSONObject("summary")
            val airTemp = weather.getDouble("air_temp_c")
            val sunUp = root.getJSONObject("solar").getDouble("altitude") > 0
            val values = if (sunUp) {
                getString(
                    R.string.utci_summary,
                    airTemp,
                    summary.getDouble("utci_min"),
                    summary.getDouble("utci_max"),
                    summary.getDouble("utci_mean"),
                )
            } else {
                getString(R.string.utci_night, airTemp, summary.getDouble("utci_mean"))
            }
            // USE-01: values always carry "추정치" and the observation they rest on.
            binding.statusText.text = getString(R.string.estimate_observed, values, observedAt.format(OBSERVED))
        }
    }

    // The server answers 404 for an instant more than a few hours past its latest
    // observation, i.e. later today than has been observed.
    private fun showNotObservedYet() {
        layers?.heatmap?.setVisible(false)
        binding.statusText.text = latestObservation?.let {
            getString(R.string.not_observed_yet, it.format(HOUR_MINUTE))
        } ?: getString(R.string.not_observed_yet_unknown)
    }

    override fun onStart() { super.onStart(); binding.mapView.onStart() }
    override fun onResume() { super.onResume(); binding.mapView.onResume() }
    override fun onPause() { binding.mapView.onPause(); super.onPause() }
    override fun onStop() { binding.mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); binding.mapView.onLowMemory() }
    override fun onDestroy() {
        shadowCall?.cancel()
        microclimateCall?.cancel()
        mapSettings.dismiss()
        binding.mapView.onDestroy()
        super.onDestroy()
    }
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.mapView.onSaveInstanceState(outState)
    }

    companion object {
        // APP-01: same point as the backend's settings.campus_latitude/longitude.
        private val CAMPUS_CENTER = LatLng(36.6282, 127.4567)
        private val SEOUL_ZONE = ZoneId.of("Asia/Seoul")
        private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")
        private val OBSERVED = DateTimeFormatter.ofPattern("M/d HH:mm")
        // APP-05: the time of day runs 06:00–20:00.
        private const val START_MINUTES = 6 * 60
        private const val END_MINUTES = 20 * 60

        private fun currentMinutes(): Int {
            val now = LocalDateTime.now(SEOUL_ZONE)
            return (now.hour * 60 + now.minute).coerceIn(START_MINUTES, END_MINUTES)
        }
    }
}
