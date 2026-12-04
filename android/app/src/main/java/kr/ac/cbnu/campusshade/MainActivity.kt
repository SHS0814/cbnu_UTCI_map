package kr.ac.cbnu.campusshade

import android.Manifest
import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PointF
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kr.ac.cbnu.campusshade.ble.BleCollectToggle
import kr.ac.cbnu.campusshade.ble.BleCollector
import kr.ac.cbnu.campusshade.ble.BlePermissions
import kr.ac.cbnu.campusshade.ble.BleStatus
import kr.ac.cbnu.campusshade.ble.BleStatusText
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.map.MapLayers
import kr.ac.cbnu.campusshade.map.PinDragger
import kr.ac.cbnu.campusshade.timetable.NextClassCard
import kr.ac.cbnu.campusshade.ui.FeltHere
import kr.ac.cbnu.campusshade.ui.ImmersiveUi
import kr.ac.cbnu.campusshade.ui.Legend
import kr.ac.cbnu.campusshade.ui.MapSettingsPanel
import kr.ac.cbnu.campusshade.ui.RouteBubble
import kr.ac.cbnu.campusshade.ui.RouteColors
import kr.ac.cbnu.campusshade.ui.RouteSheet
import kr.ac.cbnu.campusshade.ui.SearchPanel
import kr.ac.cbnu.campusshade.ui.SensorSheet
import kr.ac.cbnu.campusshade.ui.SettingsDrawer
import kr.ac.cbnu.campusshade.ui.TimeCardLabel
import kr.ac.cbnu.campusshade.ui.TimeSheet
import kr.ac.cbnu.campusshade.ui.WeatherCard
import okhttp3.Call
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.engine.LocationEngineCallback
import org.maplibre.android.location.engine.LocationEngineRequest
import org.maplibre.android.location.engine.LocationEngineResult
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/**
 * The one screen. It keeps what has been chosen (time, layers, route ends,
 * where you are) and asks the API; the map layers (map/) draw the answers and
 * the panels (ui/) show them and report what the user picks.
 */
class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var api: ApiClient
    private lateinit var settings: AppSettings
    // 시각 선택은 바텀시트, 지도 설정은 왼쪽 설정 메뉴에 담는다. 한 번 만들어 두고 다시 연다.
    private lateinit var timeSheet: TimeSheet
    private lateinit var settingsDrawer: SettingsDrawer
    private lateinit var mapSettings: MapSettingsPanel
    private lateinit var search: SearchPanel
    private lateinit var routeSheet: RouteSheet
    private lateinit var weatherCard: WeatherCard
    private lateinit var legend: Legend
    private lateinit var feltHere: FeltHere
    // 몰입 모드: 빈 지도를 탭하면 지도 위 UI를 모두 치운다. 앱을 켤 때마다 보임으로 시작한다.
    private lateinit var immersive: ImmersiveUi
    private lateinit var nextClass: NextClassCard
    // 폰으로 센서 수집(BLE): 권한 요청을 등록하므로 Activity 프로퍼티로 만든다. 스캔은 앱이 화면에 있을 때만 (BleCollector).
    private val bleToggle = BleCollectToggle(this) { on -> onBleCollectResult(on) }
    // 상태 줄만 바꾼다. 스위치는 bleToggle의 결과로만 움직인다 (권한 대화상자 중에 되돌아가지 않게).
    private val bleListener: (BleStatus) -> Unit = { status -> settingsDrawer.showBleStatus(BleStatusText.describe(status)) }
    private val handler = Handler(Looper.getMainLooper())
    private var map: MapLibreMap? = null
    private var mapStyle: Style? = null
    private var layers: MapLayers? = null
    private var shadowCall: Call? = null
    private var microclimateCall: Call? = null
    private var weatherCall: Call? = null
    private var selectedMinutes = 14 * 60
    // 시각 카드의 "현재 시각"/"선택 시각": 날짜나 시각을 직접 고르면 false
    private var followingNow = true
    // 지도 설정: 아래 기본값은 첫 실행용이고, onCreate에서 AppSettings에 남은 값으로 바꾼다.
    private var is3d = true
    private var showHeatmap = true
    private var showSatellite = true
    private var showWind = false
    private var windCall: Call? = null
    // 센서 위치: 기본으로 보이고, 누르면 정보 시트를 연다.
    private var showSensors = true
    private var sensors: List<SensorSite> = emptyList()
    private lateinit var sensorSheet: SensorSheet

    // 내 위치 체감온도: '지금'의 UTCI 격자와 최근 위치
    private var feltGrid: UtciGrid? = null
    private var feltCall: Call? = null
    private var myLocation: Location? = null
    private var locationUpdatesOn = false
    private val locationCallback = object : LocationEngineCallback<LocationEngineResult> {
        override fun onSuccess(result: LocationEngineResult?) {
            result?.lastLocation?.let {
                myLocation = it
                updateFeltHere()
                if (navigating) onNavLocation(it)
            }
        }
        override fun onFailure(exception: Exception) = Unit
    }

    // 길찾기: 출발지·도착지(검색한 건물 또는 지도에서 길게 누른 곳)
    private var routeStart: Place? = null
    private var routeEnd: Place? = null
    private var routeCall: Call? = null
    // 받은 경로들과 그중 고른 것 (처음에는 추천 경로)
    private var routeResult: RouteResult? = null
    private var selectedRoute: String? = null
    // 지금 보이는 경로들을 구한 출발·도착 (시각만 바꿔 다시 구한 것인지 알려고)
    // 안내 중 (아래 '안내' 부분)
    private var navigating = false
    private var routedEnds: Pair<Place, Place>? = null

    private val locationPermissionRequest =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) {
                if (navAfterPermission) startNavigation() else { feltHere.requestFlash(); showMyLocation() }
            } else {
                Toast.makeText(this, R.string.location_denied, Toast.LENGTH_LONG).show()
            }
        }

    // Shadows and felt temperature are shown for today when the server keeps its
    // weather current (API허브), otherwise for the last fully observed day.
    private var dataDate: LocalDate = LocalDate.now(SEOUL_ZONE)
    // The date "현재 시각" returns to, and the range the date picker allows;
    // both come from /api/weather/period.
    private var defaultDate: LocalDate = dataDate
    private var firstDate: LocalDate? = null
    private var latestObservation: LocalDateTime? = null
    private val debounceRequest = Runnable { requestForSelectedTime() }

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

        settings = AppSettings(this)
        // 지난번에 고른 지도 설정으로 시작한다.
        is3d = settings.is3d
        showSatellite = settings.satellite
        showHeatmap = settings.heatmap
        showWind = settings.wind
        showSensors = settings.sensors
        api = ApiClient(this) { binding.statusText.text = it }
        timeSheet = TimeSheet(this, binding)
        settingsDrawer = SettingsDrawer(this, binding)
        mapSettings = settingsDrawer.mapSettings
        sensorSheet = SensorSheet(this)
        search = SearchPanel(this, binding)
        routeSheet = RouteSheet(this, binding)
        weatherCard = WeatherCard(this, binding) { isNow() }
        legend = Legend(binding.legend)
        feltHere = FeltHere(this, binding)
        immersive = ImmersiveUi(this, binding)
        nextClass = NextClassCard(this, binding, { myLocation }) { building -> routeToClass(building) }
        // 몰입 모드보다 나중에 등록해 뒤로 가기를 먼저 받는다: 안내 중이면 안내를 끝낸다.
        onBackPressedDispatcher.addCallback(this, navBack)
        configureBleCollect()

        setToCurrentTime(requestImmediately = false)
        configureControls()
        configureSearch()
        updateDataDateLabel()
        requestWeather()
        binding.mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.cameraPosition = CameraPosition.Builder()
                .target(CAMPUS_CENTER)
                .zoom(16.2)
                .tilt(if (is3d) MapStyle.TILT_3D else 0.0)
                .build()
            // 나침반은 직접 그린 버튼을 쓰고, 저작권 표시는 아래 카드에 모아 둔다.
            mapLibreMap.uiSettings.isCompassEnabled = false
            mapLibreMap.uiSettings.isLogoEnabled = false
            mapLibreMap.uiSettings.isAttributionEnabled = false
            // 숨김 중에 길게 눌러 고르면 경로 안내가 보이도록 UI를 다시 꺼낸다.
            mapLibreMap.addOnMapLongClickListener { point ->
                // 안내 중에는 출발·도착을 바꾸지 않는다.
                if (!navigating) { immersive.show(); search.hideResults(); pickRoutePoint(point) }
                true
            }
            mapLibreMap.addOnMapClickListener { point -> onMapTapped(point) }
            configurePinDragging(mapLibreMap)
            mapLibreMap.addOnCameraMoveListener { updateCompass() }
            mapLibreMap.addOnCameraIdleListener { updateCompass() }
            mapLibreMap.setStyle(Style.Builder().fromUri(MapStyle.BASE_STYLE_URL)) { style ->
                mapStyle = style
                installDataLayers(style)
                requestBuildings()
                requestSensors()
                // 권한을 이미 받았다면 내 위치 점과 체감 효과를 바로 켠다 (카메라는 그대로).
                activateLocation()
                requestDataDateThenRefresh()
            }
        }
    }

    private fun configureControls() {
        timeSheet.onSlide = { progress, fromUser ->
            selectedMinutes = START_MINUTES + progress
            followingNow = TimeCardLabel.followsNow(followingNow, if (fromUser) TimeCardLabel.Change.SLIDER_BY_USER else TimeCardLabel.Change.SLIDER_BY_CODE)
            updateTimeLabel()
            // APP-05: ask again 400 ms after the slider stops.
            if (fromUser) {
                handler.removeCallbacks(debounceRequest)
                handler.postDelayed(debounceRequest, 400)
            }
        }
        timeSheet.onNow = {
            dataDate = defaultDate
            setToCurrentTime(requestImmediately = true)
            updateDataDateLabel()
            requestWeather()
        }
        timeSheet.onPickDate = { pickDate() }

        mapSettings.on3dPicked = { if (it != is3d) toggleViewMode() }
        mapSettings.onSatellitePicked = { if (it != showSatellite) toggleBaseMap() }
        mapSettings.onHeatmapPicked = { if (it != showHeatmap) toggleLayerMode() }
        mapSettings.onWindPicked = { if (it != showWind) toggleWind() }
        mapSettings.onSensorsPicked = {
            if (it != showSensors) {
                showSensors = !showSensors
                settings.sensors = showSensors
                updateSensors()
            }
        }

        binding.compassButton.setOnClickListener {
            map?.animateCamera(CameraUpdateFactory.bearingTo(0.0), 400)
        }
        binding.myLocationButton.setOnClickListener { onMyLocationClicked() }
        routeSheet.onClear = { clearRoute() }
        routeSheet.onSelect = { kind -> selectRoute(kind) }
        routeSheet.onStartNavigation = { startNavigation() }
        binding.navEndButton.setOnClickListener { endNavigation() }
        binding.navRerouteButton.setOnClickListener { reroute() }
        search.onClearRoute = { clearRoute() }
        search.onSelectionChanged = { open -> if (open) routeSheet.fold() else routeSheet.unfold() }
        binding.infoToggle.setOnClickListener { setBottomBarCollapsed(!settings.bottomBarCollapsed) }
        settingsDrawer.onBottomBarCollapsedPicked = { if (it != settings.bottomBarCollapsed) setBottomBarCollapsed(it) }
        showBottomBarCollapsed(settings.bottomBarCollapsed)
        updateViewModeButton()
        updateLayerMode()
        updateBaseMapButton()
        updateWindButton()
        updateSensors()
    }

    // 지난번에 켜 두었고 권한이 그대로면 다시 켠다 (블루투스가 꺼져 있으면 상태 줄이 알린다).
    // 권한이 사라졌으면 끈 것으로 돌린다: 권한은 스위치를 켤 때만 묻는다.
    private fun configureBleCollect() {
        val collector = BleCollector.get(this)
        if (settings.bleCollect) {
            if (BlePermissions.missing(this).isEmpty()) collector.start() else settings.bleCollect = false
        }
        settingsDrawer.onBleCollectPicked = { on ->
            if (on != bleToggle.isOn) if (on) bleToggle.turnOn() else bleToggle.turnOff()
        }
        settingsDrawer.showBleCollect(bleToggle.isOn)
        collector.addListener(bleListener)
    }

    private fun onBleCollectResult(on: Boolean) {
        settings.bleCollect = on
        settingsDrawer.showBleCollect(on)
    }

    // 아래 정보 바: 접으면 범례·상태·출처를 숨기고 손잡이("ⓘ 지도 정보·출처")만 남긴다.
    // 경로 줄은 지우기 버튼이 있어 접어도 그대로 보인다.
    private fun setBottomBarCollapsed(collapsed: Boolean) {
        settings.bottomBarCollapsed = collapsed
        showBottomBarCollapsed(collapsed)
    }

    private fun showBottomBarCollapsed(collapsed: Boolean) {
        binding.infoDetails.visibility = if (collapsed) View.GONE else View.VISIBLE
        binding.infoToggleLabel.visibility = if (collapsed) View.VISIBLE else View.GONE
        binding.infoToggleChevron.rotation = if (collapsed) 180f else 0f
        binding.infoToggle.contentDescription = getString(if (collapsed) R.string.info_expand else R.string.info_collapse)
        settingsDrawer.showBottomBarCollapsed(collapsed)
    }

    private fun toggleViewMode() {
        is3d = !is3d
        settings.is3d = is3d
        val tilt = if (is3d) MapStyle.TILT_3D else 0.0
        map?.animateCamera(CameraUpdateFactory.tiltTo(tilt), 600)
        updateViewModeButton()
    }

    private fun updateViewModeButton() = mapSettings.show3d(is3d)

    // The heatmap already accounts for shade, so it replaces the shadow layer
    // instead of being drawn on top of it.
    private fun toggleLayerMode() {
        showHeatmap = !showHeatmap
        settings.heatmap = showHeatmap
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

    private fun toggleBaseMap() {
        showSatellite = !showSatellite
        settings.satellite = showSatellite
        updateBaseMap()
    }

    private fun updateBaseMapButton() = mapSettings.showSatellite(showSatellite)

    // 위성사진은 기본 지도 위, 라벨 아래에 깔아서 도로명·건물명은 그대로 보이게 한다.
    private fun updateBaseMap() {
        updateBaseMapButton()
        layers?.satellite?.setVisible(showSatellite)
        layers?.heatmap?.setOverSatellite(showSatellite)
    }

    private fun toggleWind() {
        showWind = !showWind
        settings.wind = showWind
        updateWindButton()
        if (showWind) {
            requestWind()
        } else {
            windCall?.cancel()
            layers?.wind?.clear()
            binding.windText.visibility = View.GONE
        }
    }

    private fun updateWindButton() = mapSettings.showWind(showWind)

    private fun updateSensors() {
        mapSettings.showSensors(showSensors)
        layers?.sensors?.setVisible(showSensors)
        if (!showSensors) sensorSheet.dismiss()
    }

    // 지도가 돌아간 만큼 바늘을 반대로 돌려 늘 북쪽을 가리키게 한다.
    private fun updateCompass() {
        val bearing = map?.cameraPosition?.bearing ?: 0.0
        binding.compassNeedle.rotation = -bearing.toFloat()
    }

    private fun pickDate() {
        DatePickerDialog(
            this,
            { _, year, month, day ->
                dataDate = LocalDate.of(year, month + 1, day)
                followingNow = TimeCardLabel.followsNow(followingNow, TimeCardLabel.Change.DATE_PICKED)
                updateDataDateLabel()
                requestForSelectedTime()
            },
            dataDate.year,
            dataDate.monthValue - 1,
            dataDate.dayOfMonth,
        ).apply {
            firstDate?.let { datePicker.minDate = it.toEpochMillis() }
            datePicker.maxDate = defaultDate.toEpochMillis()
        }.show()
    }

    private fun LocalDate.toEpochMillis(): Long = atStartOfDay(SEOUL_ZONE).toInstant().toEpochMilli()

    private fun setToCurrentTime(requestImmediately: Boolean) {
        val now = LocalDateTime.now(SEOUL_ZONE)
        selectedMinutes = (now.hour * 60 + now.minute).coerceIn(START_MINUTES, END_MINUTES)
        followingNow = TimeCardLabel.followsNow(followingNow, TimeCardLabel.Change.NOW)
        timeSheet.setProgress(selectedMinutes - START_MINUTES)
        updateTimeLabel()
        if (requestImmediately) requestForSelectedTime()
    }

    private fun updateTimeLabel() {
        timeSheet.showSelectedTime(selectedMinutes)
        updateTimeCard()
    }

    private fun updateTimeCard() {
        timeSheet.showCard(followingNow, selectedMinutes, dataDate, LocalDate.now(SEOUL_ZONE))
        // 과거나 다른 시각을 보면 내 위치 체감 효과는 끈다.
        updateFeltHere()
    }

    private fun updateDataDateLabel(observedAt: LocalDateTime? = null) {
        timeSheet.showDataDate(dataDate, LocalDate.now(SEOUL_ZONE), observedAt)
        updateTimeCard()
    }

    // ---- 건물 검색 ----

    private fun configureSearch() {
        search.onFocus = { building ->
            map?.animateCamera(CameraUpdateFactory.newLatLngZoom(building.latLng(), SELECTED_ZOOM), 700)
        }
        search.onRouteEnd = { building, start -> useBuildingAsRouteEnd(building, start) }
    }

    private fun Building.latLng() = LatLng(latitude, longitude)

    // ---- 지도 누르기: 센서 → 건물 ----

    // 지도 한 번 탭 (끌기·확대·두 번 탭은 오지 않는다). 무엇을 할지는 Immersive.onMapTap이 정한다:
    // 열린 검색 결과·선택 카드는 먼저 닫고, 센서·건물은 원래 동작, 빈 지도만 몰입 모드를 켜고 끈다.
    private fun onMapTapped(point: LatLng): Boolean {
        val map = map ?: return false
        val screen = map.projection.toScreenLocation(point)
        val sensor = sensorAt(screen)
        val routeKind = if (sensor == null) routeAt(screen) else null
        val building = if (sensor == null && routeKind == null) buildingAt(screen) else null
        val target = when {
            sensor != null -> TapTarget.SENSOR
            routeKind != null -> TapTarget.ROUTE
            building != null -> TapTarget.BUILDING
            else -> TapTarget.EMPTY
        }
        val selectionOpen = binding.selectionCard.visibility == View.VISIBLE
        when (Immersive.onMapTap(immersive.isHidden, search.isShowingResults, selectionOpen, target, navigating)) {
            MapTapAction.CLOSE_SEARCH_RESULTS -> search.hideResults()
            MapTapAction.CLOSE_SELECTION -> search.hideSelection()
            MapTapAction.OPEN_SENSOR -> sensorSheet.show(sensor ?: return true)
            MapTapAction.SELECT_ROUTE -> selectRoute(routeKind ?: return true)
            MapTapAction.SELECT_BUILDING -> search.select(building ?: return true, moveCamera = false)
            MapTapAction.SELECT_BUILDING_AND_SHOW_UI -> {
                search.select(building ?: return true, moveCamera = false)
                immersive.show()
            }
            MapTapAction.HIDE_UI -> immersive.hide()
            MapTapAction.SHOW_UI -> immersive.show()
            null -> Unit
        }
        return true
    }

    // 센서 점은 작아서 손가락 크기만큼 넓게 찾는다.
    private fun sensorAt(screen: PointF): SensorSite? {
        if (!showSensors) return null
        val map = map ?: return null
        val slop = SENSOR_TAP_DP * resources.displayMetrics.density
        return layers?.sensors?.sensorAt(map, screen, slop, sensors)
    }

    // 경로 선은 가늘어서 손가락 크기만큼 넓게 찾는다.
    private fun routeAt(screen: PointF): String? {
        if (routeResult == null) return null
        val map = map ?: return null
        return layers?.routes?.routeAt(map, screen, ROUTE_TAP_DP * resources.displayMetrics.density)
    }

    private fun buildingAt(screen: PointF): Building? {
        val map = map ?: return null
        return layers?.buildings?.buildingAt(map, screen, search.buildings)
    }

    // ---- 출발·도착 핀 끌기 ----

    private fun configurePinDragging(mapLibreMap: MapLibreMap) {
        PinDragger(binding.mapView, mapLibreMap, object : PinDragger.Pins {
            override fun place(role: String): Place? = if (role == "start") routeStart else routeEnd

            override fun move(role: String, place: Place?) {
                if (role == "start") routeStart = place else routeEnd = place
                showRouteEnds()
            }

            override fun drop(role: String, screen: PointF) = finishPinDrag(role, screen)
        }).attach()
    }

    // 놓은 자리가 건물이면 그 이름을, 아니면 "지도에서 고른 곳"으로 부르고 경로를 다시 구한다.
    private fun finishPinDrag(role: String, screen: PointF) {
        val map = map ?: return
        val point = map.projection.fromScreenLocation(screen)
        val name = buildingAt(screen)?.label ?: getString(R.string.route_map_point)
        val place = Place(name, point)
        if (role == "start") routeStart = place else routeEnd = place
        search.hideResults()
        onRouteEndsChanged()
    }

    // ---- 길찾기 ----

    private fun useBuildingAsRouteEnd(building: Building, start: Boolean) {
        val place = Place(building.label, building.latLng())
        if (start) routeStart = place else routeEnd = place
        search.hideSelection()
        onRouteEndsChanged()
    }

    // 다음 수업 카드: 내 위치에서 그 건물까지. 위치를 모르면 출발지를 고르게 한다.
    private fun routeToClass(building: Building) {
        immersive.show()
        routeStart = myLocation?.let { Place(getString(R.string.next_class_my_location), LatLng(it.latitude, it.longitude)) }
        if (routeStart == null) Toast.makeText(this, R.string.next_class_pick_start, Toast.LENGTH_LONG).show()
        useBuildingAsRouteEnd(building, start = false)
    }

    private fun pickRoutePoint(point: LatLng) {
        val place = Place(getString(R.string.route_map_point), point)
        when {
            // 이미 경로가 있으면 새 출발지부터 다시 고른다.
            routeStart != null && routeEnd != null -> { routeStart = place; routeEnd = null }
            routeStart == null -> routeStart = place
            else -> routeEnd = place
        }
        onRouteEndsChanged()
    }

    // 출발·도착이 다 정해지면 경로를 구하고, 하나만 있으면 나머지를 고르라고 안내한다.
    private fun onRouteEndsChanged() {
        showRouteEnds()
        val start = routeStart
        val end = routeEnd
        if (start != null && end != null) {
            requestRoute()
            return
        }
        routeCall?.cancel()
        clearRouteLines()
        if (start == null && end == null) routeSheet.hide() else routeSheet.showPicking(start?.name, end?.name)
    }

    // ---- 내 위치 ----

    private fun onMyLocationClicked() {
        if (navigating) {
            // 지도를 움직여 따라가기가 풀렸으면 다시 따라간다.
            followWhileNavigating()
            return
        }
        if (hasLocationPermission()) {
            feltHere.requestFlash()
            showMyLocation()
        } else {
            locationPermissionRequest.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    private fun hasLocationPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    /** Shows the location puck and starts location updates; false without a map or permission. */
    @SuppressLint("MissingPermission")
    private fun activateLocation(): Boolean {
        val map = map ?: return false
        val style = mapStyle ?: return false
        if (!hasLocationPermission()) return false
        val component = map.locationComponent
        if (!component.isLocationComponentActivated) {
            component.activateLocationComponent(
                LocationComponentActivationOptions.builder(this, style)
                    .useDefaultLocationEngine(true)
                    .build()
            )
        }
        component.isLocationComponentEnabled = true
        component.renderMode = RenderMode.COMPASS
        startLocationUpdates()
        component.lastKnownLocation?.let { myLocation = it }
        if (!showHeatmap && feltGrid == null) requestFeltGrid()
        updateFeltHere()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (locationUpdatesOn || !hasLocationPermission()) return
        val engine = map?.locationComponent?.takeIf { it.isLocationComponentActivated }?.locationEngine ?: return
        // 안내 중에는 1초마다, 평소에는 5초마다
        val interval = if (navigating) NAV_LOCATION_INTERVAL_MS else LOCATION_INTERVAL_MS
        engine.requestLocationUpdates(
            LocationEngineRequest.Builder(interval)
                .setPriority(LocationEngineRequest.PRIORITY_HIGH_ACCURACY)
                .setFastestInterval(interval / 2)
                .build(),
            locationCallback,
            Looper.getMainLooper(),
        )
        locationUpdatesOn = true
    }

    private fun stopLocationUpdates() {
        if (!locationUpdatesOn) return
        map?.locationComponent?.locationEngine?.removeLocationUpdates(locationCallback)
        locationUpdatesOn = false
    }

    // Called only once a location permission is granted.
    private fun showMyLocation() {
        val map = map
        if (map == null || !activateLocation()) {
            Toast.makeText(this, R.string.location_searching, Toast.LENGTH_SHORT).show()
            return
        }
        val component = map.locationComponent
        val last = component.lastKnownLocation
        if (last == null) {
            // 위치가 잡히면 카메라가 따라가게 하고, 사용자가 지도를 움직이면 풀린다.
            component.cameraMode = CameraMode.TRACKING
            Toast.makeText(this, R.string.location_searching, Toast.LENGTH_SHORT).show()
        } else {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.latitude, last.longitude), SELECTED_ZOOM), 700)
        }
    }

    // ---- 내 위치 체감온도 ----

    /** True when the selected date and time are now (the slider runs 00:00–23:59). */
    private fun isNow(): Boolean {
        val now = LocalDateTime.now(SEOUL_ZONE)
        return followingNow && dataDate == now.toLocalDate() &&
            abs(selectedMinutes - (now.hour * 60 + now.minute)) <= NOW_TOLERANCE_MINUTES
    }

    /**
     * Edge effect and "내 위치 체감" line from the UTCI cells within about 10 m of
     * where you are, only while looking at now and standing on the campus grid.
     */
    private fun updateFeltHere() {
        if (!::feltHere.isInitialized) return
        val grid = feltGrid
        val location = myLocation
        val utci = if (grid != null && location != null && isNow() && hasLocationPermission()) {
            grid.medianAround(location.latitude, location.longitude, FELT_RADIUS_M)
        } else {
            null
        }
        feltHere.show(utci)
    }

    // In shadow mode the heatmap is not fetched, so get the grid alone for the effect.
    private fun requestFeltGrid() {
        if (mapStyle == null || !isNow() || !hasLocationPermission()) return
        val url = api.url("api/microclimate").addQueryParameter("datetime", selectedDateTime()).build()
        feltCall = api.fetchJson(
            url,
            feltCall,
            onError = { feltGrid = null; updateFeltHere() },
            reportErrors = false,
            parse = UtciHeatmap::fromResponse,
        ) { _, heatmap ->
            feltGrid = heatmap.grid
            updateFeltHere()
        }
    }

    // ---- 바람 ----

    private fun requestWind() {
        if (mapStyle == null || !showWind) return
        binding.windText.visibility = View.VISIBLE
        binding.windText.text = getString(R.string.wind_loading)
        val url = api.url("api/wind").addQueryParameter("datetime", selectedDateTime()).build()
        windCall = api.fetchJson(
            url,
            windCall,
            onError = { code ->
                layers?.wind?.clear()
                binding.windText.text = if (code == null) getString(R.string.network_error, "")
                else if (code == 404) getString(R.string.wind_unavailable) else getString(R.string.http_error, code)
            },
            reportErrors = false,
        ) { root ->
            if (!showWind) return@fetchJson
            layers?.wind?.show(root.toString())
            val wind = root.getJSONObject("wind")
            val speed = wind.optDouble("asos_speed_ms", 0.0)
            val direction = wind.optDouble("direction_deg", Double.NaN)
            binding.windText.text = when {
                direction.isNaN() -> getString(R.string.wind_calm)
                wind.optBoolean("wind_field") -> getString(R.string.wind_field, WindDirection.name(direction), speed)
                else -> getString(R.string.wind_uniform, WindDirection.name(direction), speed)
            }
        }
    }

    // ---- 현재 날씨 ----

    private fun requestWeather() {
        weatherCall = api.fetchJson(
            api.url("api/weather").build(),
            weatherCall,
            onError = { weatherCard.onError() },
            reportErrors = false,
        ) { root -> weatherCard.show(root) }
    }

    // ---- 지도 데이터 ----

    private fun installDataLayers(style: Style) {
        layers = MapLayers(style, this)
        updateLayerMode()
        updateBaseMap()
        updateSensors()
    }

    private fun showHeatmap(heatmap: UtciHeatmap) {
        val layers = layers ?: return
        if (layers.heatmap.show(heatmap)) {
            updateLayerMode()
            updateBaseMap()
        } else {
            updateLayerMode()
        }
    }

    private fun requestBuildings() {
        api.fetchJson(api.url("api/buildings").build(), null) { root ->
            layers?.buildings?.show(root.toString())
            search.buildings = Places.buildings(root)
            nextClass.buildings = search.buildings
        }
    }

    private fun requestSensors() {
        api.fetchJson(api.url("api/sensors").build(), null) { root ->
            layers?.sensors?.show(root.toString())
            sensors = Places.sensors(root)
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
            firstDate = OffsetDateTime.parse(root.getString("start"))
                .atZoneSameInstant(SEOUL_ZONE).toLocalDate()
            val today = LocalDate.now(SEOUL_ZONE)
            defaultDate = if (root.getBoolean("realtime") && latest.toLocalDate() == today) {
                today
            } else {
                LocalDate.parse(root.getString("latest_full_date"))
            }
            dataDate = defaultDate
            updateDataDateLabel()
            requestForSelectedTime()
        }
    }

    private fun requestForSelectedTime() {
        if (mapStyle == null) return
        if (showHeatmap) requestMicroclimate() else { requestShadows(); requestFeltGrid() }
        if (showWind) requestWind()
        // 그늘은 시각마다 달라지므로 경로도 같은 시각으로 다시 구한다.
        requestRoute()
    }

    private fun requestRoute() {
        val start = routeStart ?: return
        val end = routeEnd ?: return
        if (mapStyle == null) return
        if (!navigating) routeSheet.showLoading(start.name, end.name)
        val url = api.url("api/route")
            .addQueryParameter("from_lat", start.point.latitude.toString())
            .addQueryParameter("from_lon", start.point.longitude.toString())
            .addQueryParameter("to_lat", end.point.latitude.toString())
            .addQueryParameter("to_lon", end.point.longitude.toString())
            .addQueryParameter("datetime", selectedDateTime())
            .build()
        routeCall = api.fetchJson(
            url,
            routeCall,
            reportErrors = false,
            onError = { code ->
                if (navigating) {
                    // 안내 중에는 지금 경로로 계속 가고, 배너에서 다시 찾게 한다.
                    showNavMessage(getString(R.string.nav_reroute_failed), reroute = true)
                } else {
                    clearRouteLines()
                    routeSheet.showError(start.name, end.name, code)
                }
            },
        ) { root ->
            val result = RouteParse.parse(root)
            if (navigating) {
                onNavRouteFound(result, start to end)
                return@fetchJson
            }
            val sameEnds = routedEnds == (start to end) && routeResult != null
            val spot = routeSheet.spot
            // 시각만 바꿔 다시 구했으면 고른 경로를 그대로 둔다.
            val keep = selectedRoute?.takeIf { sameEnds && result.route(it) != null }
            routeResult = result
            routedEnds = start to end
            selectedRoute = keep ?: result.recommended
            showSelectedRoute()
            moveRouteSheet(RouteSheetState.afterRoutes(sameEnds, spot), fitCamera = !sameEnds)
        }
    }

    /**
     * Picks [kind] among the routes shown: its card is outlined and its line
     * drawn on top. The sheet folds to the pick's summary and the camera fits
     * the pick in the map left above it.
     */
    private fun selectRoute(kind: String) {
        if (routeResult?.route(kind) == null) return
        if (kind != selectedRoute) {
            selectedRoute = kind
            showSelectedRoute()
        }
        moveRouteSheet(RouteSheetState.afterSelect(), fitCamera = true)
    }

    private fun moveRouteSheet(to: SheetSpot, fitCamera: Boolean) {
        routeSheet.moveTo(to) { sheetHeight -> if (fitCamera) fitSelectedRoute(sheetHeight) }
    }

    /**
     * Moves the camera so the whole selected route shows between the search bar
     * and the route sheet ([sheetHeight] px), or the weather and time cards when
     * they stand above the folded sheet. Fitted flat: with the 3D tilt the
     * far end would shrink toward the horizon and the padding would not hold.
     * The 3D tilt comes back with navigation or once the route is cleared.
     */
    private fun fitSelectedRoute(sheetHeight: Int) {
        val map = map ?: return
        val route = routeResult?.route(selectedRoute) ?: return
        if (navigating) return
        val bounds = try {
            LatLngBounds.Builder().includes(route.coordinates.map { LatLng(it.lat, it.lon) }).build()
        } catch (e: RuntimeException) {
            return // 한 점뿐인 경로
        }
        val d = resources.displayMetrics.density
        val mapAt = IntArray(2).also { binding.mapView.getLocationOnScreen(it) }
        val barAt = IntArray(2).also { binding.searchContainer.getLocationOnScreen(it) }
        // 접힌 시트 위로 날씨·시각 카드가 떠 있으면 그 위까지만 쓴다 (몰입 모드로 치웠으면 시트만).
        val controlsTop = listOf(binding.leftControls, binding.rightControls)
            .minOf { v -> IntArray(2).also { v.getLocationOnScreen(it) }[1] - mapAt[1] }
        val controlsHeight = if (immersive.isHidden) 0 else binding.mapView.height - controlsTop
        val padding = RouteCamera.padding(
            screenHeight = binding.mapView.height,
            topBarBottom = barAt[1] - mapAt[1] + binding.searchContainer.height,
            sheetHeight = maxOf(sheetHeight, controlsHeight),
            margin = (ROUTE_FIT_MARGIN_DP * d).toInt(),
            minSpan = (ROUTE_FIT_MIN_SPAN_DP * d).toInt(),
        )
        map.animateCamera(
            CameraUpdateFactory.newLatLngBounds(
                bounds, map.cameraPosition.bearing, 0.0, padding.left, padding.top, padding.right, padding.bottom,
            ),
            600,
        )
    }

    private fun showSelectedRoute() {
        val result = routeResult ?: return
        val start = routeStart ?: return
        val end = routeEnd ?: return
        val chosen = result.route(selectedRoute)
        val bubble = chosen?.let { RoutePlan.bubbleText(it, result.shortest) }?.let { text ->
            val shade = RoutePlan.metric(chosen, result.shortest).shade
            RouteBubble.render(this, text, if (shade) RouteColors.SHADE_TEXT else RouteColors.SUN)
        }
        layers?.routes?.showRoutes(result.routes, selectedRoute, bubble)
        routeSheet.showRoutes(start.name, end.name, result, selectedRoute)
        search.showRouteDestination(end.name)
        nextClass.showRoute(end.point, chosen?.walkMinutes)
    }

    // ---- 안내 ----

    private var navRoute: RouteOption? = null
    private var navTurns: List<Turn> = emptyList()
    // 경로 위 진행 거리: 뒤로 튀지 않게 다음 계산에 넘긴다.
    private var navAlong: Double? = null
    private var navArrived = false
    // 위치가 없을 때 건 따라가기는 확대·기울기를 건너뛰므로, 첫 위치가 오면 다시 건다.
    private var navCameraPending = false
    // 위치 권한을 받으면 바로 안내를 시작한다.
    private var navAfterPermission = false
    private val navBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = endNavigation()
    }
    private val endNavAfterArrival = Runnable { endNavigation() }

    /**
     * '안내 시작': follows the walker along the selected route with a banner
     * (next bend, remaining distance and time, 안내 끝), the camera tracking
     * the GPS heading and location every second. The route sheet and search
     * bar step aside, and a tap on the map no longer hides the UI.
     */
    private fun startNavigation() {
        val route = routeResult?.route(selectedRoute) ?: return
        if (!hasLocationPermission()) {
            navAfterPermission = true
            Toast.makeText(this, R.string.nav_need_location, Toast.LENGTH_SHORT).show()
            locationPermissionRequest.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        navAfterPermission = false
        if (!activateLocation()) {
            Toast.makeText(this, R.string.location_searching, Toast.LENGTH_SHORT).show()
            return
        }
        navigating = true
        navBack.isEnabled = true
        immersive.show()
        search.hideResults()
        search.hideSelection()
        routeSheet.hide()
        binding.searchContainer.visibility = View.INVISIBLE
        binding.navBanner.visibility = View.VISIBLE
        followRoute(route)
        // 1초마다 위치를 받도록 다시 건다.
        stopLocationUpdates()
        startLocationUpdates()
        map?.locationComponent?.renderMode = RenderMode.GPS
        followWhileNavigating()
        val here = myLocation
        if (here != null) onNavLocation(here) else showNavMessage(getString(R.string.nav_finding), reroute = false)
    }

    private fun followRoute(route: RouteOption) {
        navRoute = route
        navTurns = Navigation.turns(route.coordinates)
        navAlong = null
        navArrived = false
        // 안내 중에는 가는 경로만 그린다.
        layers?.routes?.showRoutes(listOf(route), route.kind, null)
    }

    @SuppressLint("MissingPermission")
    private fun followWhileNavigating() {
        val component = map?.locationComponent?.takeIf { it.isLocationComponentActivated } ?: return
        navCameraPending = component.lastKnownLocation == null
        component.setCameraMode(
            CameraMode.TRACKING_GPS, 750, NAV_ZOOM, null, if (is3d) MapStyle.TILT_3D else 0.0, null,
        )
    }

    private fun onNavLocation(location: Location) {
        val route = navRoute ?: return
        if (navArrived) return
        if (navCameraPending) handler.post { if (navigating) followWhileNavigating() }
        val state = Navigation.state(
            route.coordinates, navTurns, route.walkMinutes, LngLat(location.longitude, location.latitude), navAlong,
        )
        if (!state.offRoute) navAlong = state.alongM
        binding.navInstruction.text = Navigation.instruction(state)
        binding.navRemaining.text = if (state.arrived) "" else Navigation.remainingText(state)
        binding.navRerouteButton.visibility = if (state.offRoute) View.VISIBLE else View.GONE
        if (state.arrived) {
            navArrived = true
            handler.postDelayed(endNavAfterArrival, ARRIVED_SHOWN_MS)
        }
    }

    private fun showNavMessage(text: String, reroute: Boolean) {
        binding.navInstruction.text = text
        binding.navRemaining.text = ""
        binding.navRerouteButton.visibility = if (reroute) View.VISIBLE else View.GONE
    }

    /** '다시 찾기': a new route from where the walker is now to the same end. */
    private fun reroute() {
        val here = myLocation ?: run {
            showNavMessage(getString(R.string.nav_finding), reroute = false)
            return
        }
        routeStart = Place(getString(R.string.nav_my_location), LatLng(here.latitude, here.longitude))
        showRouteEnds()
        showNavMessage(getString(R.string.nav_rerouting), reroute = false)
        requestRoute()
    }

    // 안내 중에 새 경로가 오면 같은 종류(없으면 추천)로 이어서 안내한다.
    private fun onNavRouteFound(result: RouteResult, ends: Pair<Place, Place>) {
        val kind = navRoute?.kind?.takeIf { result.route(it) != null } ?: result.recommended
        val route = result.route(kind)
        if (route == null) {
            showNavMessage(getString(R.string.nav_reroute_failed), reroute = true)
            return
        }
        routeResult = result
        routedEnds = ends
        selectedRoute = kind
        followRoute(route)
        myLocation?.let { onNavLocation(it) }
    }

    /** '안내 끝', back, or 4 s after arriving: the map, search bar and route sheet come back. */
    private fun endNavigation() {
        handler.removeCallbacks(endNavAfterArrival)
        if (!navigating) return
        navigating = false
        navBack.isEnabled = false
        navRoute = null
        binding.navBanner.visibility = View.GONE
        binding.searchContainer.visibility = View.VISIBLE
        map?.locationComponent?.takeIf { it.isLocationComponentActivated }?.let {
            it.cameraMode = CameraMode.NONE
            it.renderMode = RenderMode.COMPASS
        }
        stopLocationUpdates()
        startLocationUpdates()
        if (routeResult != null) {
            showSelectedRoute()
            moveRouteSheet(SheetSpot.COLLAPSED, fitCamera = true)
        }
    }

    /** No route lines, e.g. with only one end chosen or after an error. */
    private fun clearRouteLines() {
        routeResult = null
        selectedRoute = null
        routedEnds = null
        layers?.routes?.clearRoutes()
        search.showRouteDestination(null)
    }

    private fun showRouteEnds() {
        layers?.routes?.showEnds(routeStart, routeEnd)
    }

    private fun clearRoute() {
        routeCall?.cancel()
        routeStart = null
        routeEnd = null
        clearRouteLines()
        showRouteEnds()
        routeSheet.hide()
        // 경로를 맞추느라 평평하게 했던 지도를 3D 설정대로 되돌린다.
        if (is3d) map?.animateCamera(CameraUpdateFactory.tiltTo(MapStyle.TILT_3D), 600)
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
        val forNow = isNow()
        val url = api.url("api/microclimate")
            .addQueryParameter("datetime", selectedDateTime())
            .build()
        microclimateCall = api.fetchJson(
            url,
            microclimateCall,
            onError = { code ->
                if (code == 404) showNotObservedYet()
                feltGrid = null
                updateFeltHere()
            },
            parse = UtciHeatmap::fromResponse,
        ) { root, heatmap ->
            showHeatmap(heatmap)
            feltGrid = if (forNow) heatmap.grid else null
            updateFeltHere()
            val weather = root.getJSONObject("weather")
            val observedAt = OffsetDateTime.parse(weather.getString("observed_at"))
                .atZoneSameInstant(SEOUL_ZONE).toLocalDateTime()
            updateDataDateLabel(observedAt)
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

    override fun onStart() {
        super.onStart()
        binding.mapView.onStart()
        if (map?.locationComponent?.isLocationComponentActivated == true) startLocationUpdates()
    }
    override fun onResume() { super.onResume(); binding.mapView.onResume() }
    override fun onPause() { binding.mapView.onPause(); super.onPause() }
    override fun onStop() { stopLocationUpdates(); binding.mapView.onStop(); super.onStop() }
    override fun onLowMemory() { super.onLowMemory(); binding.mapView.onLowMemory() }
    override fun onDestroy() {
        shadowCall?.cancel()
        microclimateCall?.cancel()
        routeCall?.cancel()
        weatherCall?.cancel()
        windCall?.cancel()
        feltCall?.cancel()
        timeSheet.dismiss()
        sensorSheet.dismiss()
        weatherCard.dismiss()
        feltHere.dispose()
        BleCollector.get(this).removeListener(bleListener)
        handler.removeCallbacksAndMessages(null)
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
        private const val SELECTED_ZOOM = 17.5
        private const val SENSOR_TAP_DP = 14f
        private const val ROUTE_TAP_DP = 12f
        private const val ROUTE_FIT_MARGIN_DP = 32f
        private const val ROUTE_FIT_MIN_SPAN_DP = 120f
        private const val LOCATION_INTERVAL_MS = 5_000L
        private const val NAV_LOCATION_INTERVAL_MS = 1_000L
        private const val NAV_ZOOM = 18.0
        private const val ARRIVED_SHOWN_MS = 4_000L
        private const val FELT_RADIUS_M = 10.0
        private const val NOW_TOLERANCE_MINUTES = 30
        // APP-05: the time of day runs 00:00–23:59 (the slider's 0–24 h; sheet_time.xml max 1439).
        private const val START_MINUTES = 0
        private const val END_MINUTES = 24 * 60 - 1
    }
}
