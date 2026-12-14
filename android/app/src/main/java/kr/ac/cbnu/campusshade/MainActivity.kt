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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kr.ac.cbnu.campusshade.ble.BleCollectToggle
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding
import kr.ac.cbnu.campusshade.friends.Friend
import kr.ac.cbnu.campusshade.friends.FriendFollow
import kr.ac.cbnu.campusshade.friends.FriendsFeature
import kr.ac.cbnu.campusshade.map.MapLayers
import kr.ac.cbnu.campusshade.map.PinDragger
import kr.ac.cbnu.campusshade.timetable.CampusBuildings
import kr.ac.cbnu.campusshade.timetable.NextClassCard
import kr.ac.cbnu.campusshade.timetable.TimetableScreen
import kr.ac.cbnu.campusshade.ui.MainTabsUi
import kr.ac.cbnu.campusshade.ui.SensorScreen
import kr.ac.cbnu.campusshade.ui.FeltHere
import kr.ac.cbnu.campusshade.ui.ImmersiveUi
import kr.ac.cbnu.campusshade.ui.Legend
import kr.ac.cbnu.campusshade.ui.MapSettingsPanel
import kr.ac.cbnu.campusshade.ui.RouteBubble
import kr.ac.cbnu.campusshade.ui.RouteColors
import kr.ac.cbnu.campusshade.ui.RouteSheet
import kr.ac.cbnu.campusshade.ui.SearchPanel
import kr.ac.cbnu.campusshade.ui.SensorSheet
import kr.ac.cbnu.campusshade.ui.MapSettingsDialog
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
    // 시각 선택과 지도 설정은 바텀시트에 담는다. 한 번 만들어 두고 다시 연다.
    private lateinit var timeSheet: TimeSheet
    private lateinit var mapSettingsDialog: MapSettingsDialog
    private lateinit var mapSettings: MapSettingsPanel
    private lateinit var search: SearchPanel
    private lateinit var routeSheet: RouteSheet
    private lateinit var weatherCard: WeatherCard
    private lateinit var legend: Legend
    private lateinit var feltHere: FeltHere
    // 몰입 모드: 빈 지도를 탭하면 지도 위 UI를 모두 치운다. 앱을 켤 때마다 보임으로 시작한다.
    private lateinit var immersive: ImmersiveUi
    private lateinit var nextClass: NextClassCard
    // 아래 탭: 지도 | 시간표 | 센서. 지도는 탭을 바꿔도 그대로 살아 있다.
    private lateinit var tabs: MainTabsUi
    private lateinit var timetable: TimetableScreen
    private lateinit var sensorScreen: SensorScreen
    // 친구 위치 공유(선택 기능): 친구 탭에서 ID를 만들기 전에는 아무것도 하지 않는다 (FriendsFeature).
    private lateinit var friends: FriendsFeature
    // 위치 권한 요청이 친구 위치 공유에서 온 것인지
    private var shareAfterPermission = false
    // 폰으로 센서 수집(BLE): 권한 요청을 등록하므로 Activity 프로퍼티로 만든다. 스캔은 앱이 화면에 있을 때만 (BleCollector).
    private val bleToggle = BleCollectToggle(this) { on -> sensorScreen.onCollectResult(on) }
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
    // 지도·센서 탭이 쓰는 목록: /api/sensors(기본) + 폰이 센서 서버에서 직접 받은 실시간 값 (LiveSensors.merge)
    private var sensors: List<SensorSite> = emptyList()
    private var baseSensors: List<SensorSite>? = null
    private var baseSensorsFailed = false
    // 센서 서버(203.255.81.72)는 학교 망에서만 닿는다: 시작할 때, 센서 탭·센서 레이어를 켤 때,
    // 앱이 화면에 있고 둘 중 하나가 보이면 1분마다 다시 받는다. 실패하면 null.
    private val liveSensorClient = LiveSensorClient()
    private var liveSensors: List<LiveSensor>? = null
    private var liveSensorsFailed = false
    private var inForeground = false
    private val liveSensorPoll = object : Runnable {
        override fun run() {
            if (liveSensorsVisible()) refreshLiveSensors()
            handler.postDelayed(this, LIVE_SENSOR_REFRESH_MS)
        }
    }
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
                // 출발지·도착지를 고르다 내 위치 버튼을 눌렀는데 위치가 아직 없었다면, 첫 위치로 채운다.
                pickMineRole?.let { role -> pickMineRole = null; if (pickRole == role) setRouteEndToMe(role, it) }
                updateFeltHere()
                if (navigating) onNavLocation(it)
                friends.onLocation()
            }
        }
        override fun onFailure(exception: Exception) = Unit
    }

    // 길찾기: 출발지·도착지(검색한 건물 또는 지도에서 길게 누른 곳)
    private var pinDragger: PinDragger? = null
    private var routeStart: Place? = null
    private var routeEnd: Place? = null
    // 경로 시트 제목에서 이름을 눌러 지도에서 고르는 중인 끝 (다음 지도 탭이 정한다)
    private var pickRole: RouteRole? = null
    private var pickMineRole: RouteRole? = null
    private val pickBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setPickRole(null)
    }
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
            if (shareAfterPermission) {
                shareAfterPermission = false
                if (granted.values.any { it }) activateLocation()
                friends.onPermissionResult(granted.values.any { it })
            } else if (granted.values.any { it }) {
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
        binding.mapView.onCreate(savedInstanceState)

        settings = AppSettings(this)
        // 지난번에 고른 지도 설정으로 시작한다.
        is3d = settings.is3d
        showSatellite = settings.satellite
        showHeatmap = settings.heatmap
        showWind = settings.wind
        showSensors = settings.sensors
        api = ApiClient(this) { showProblem(it) }
        timeSheet = TimeSheet(this, binding)
        mapSettingsDialog = MapSettingsDialog(this, binding.mapSettingsButton)
        mapSettings = mapSettingsDialog.panel
        sensorSheet = SensorSheet(this)
        search = SearchPanel(this, binding)
        routeSheet = RouteSheet(this, binding)
        weatherCard = WeatherCard(this, binding) { isNow() }
        legend = Legend(weatherCard.sheet)
        binding.attributionButton.setOnClickListener { showAttribution() }
        // 현재 날씨·현재 시각 카드는 알약 모양 (cardCornerRadius가 XML 모양 지정을 덮어써서 여기서 정한다).
        listOf(binding.weatherCard, binding.timeCard).forEach { card ->
            card.shapeAppearanceModel = card.shapeAppearanceModel.toBuilder()
                .setAllCornerSizes(com.google.android.material.shape.RelativeCornerSize(0.5f)).build()
        }
        feltHere = FeltHere(this, binding)
        immersive = ImmersiveUi(this, binding)
        tabs = MainTabsUi(this, binding)
        nextClass = NextClassCard(this, binding, { myLocation }, { tabs.select(MainTab.TIMETABLE) }) { place -> routeToClass(place) }
        timetable = TimetableScreen(this, binding.timetableScreen) { nextClass.reload() }
        sensorScreen = SensorScreen(this, binding.sensorScreen, settings, bleToggle) { site -> showSensorOnMap(site) }
        friends = FriendsFeature(this, friendsHost)
        friends.mapVisible = settings.friendsOnMap
        friends.onActiveChanged = { mapSettings.setFriendsAvailable(it) }
        tabs.onTabChanged = { tab ->
            when (tab) {
                MainTab.TIMETABLE -> timetable.onShown()
                MainTab.SENSORS -> { sensorScreen.onShown(); refreshLiveSensors() }
                MainTab.MAP, MainTab.FRIENDS -> Unit
            }
            friends.onTabChanged(tab)
            if (tab != MainTab.MAP) setPickRole(null)
        }
        // 몰입 모드보다 나중에 등록해 뒤로 가기를 먼저 받는다: 안내 중이면 안내를 끝낸다.
        onBackPressedDispatcher.addCallback(this, navBack)
        // 지도에서 고르기는 안내 중에는 없으므로 순서는 상관없다: 뒤로 가기는 고르기만 취소한다.
        onBackPressedDispatcher.addCallback(this, pickBack)

        setToCurrentTime(requestImmediately = false)
        configureControls()
        configureSearch()
        // 경로 시트는 지도 탭에 늘 접혀 있다: "출발지 → 도착지"를 눌러 지도에서 고른다.
        routeSheet.showEmpty()
        updateDataDateLabel()
        requestWeather()
        binding.mapView.getMapAsync { mapLibreMap ->
            map = mapLibreMap
            mapLibreMap.cameraPosition = CameraPosition.Builder()
                .target(MapStyle.CAMPUS_CENTER)
                .zoom(MapStyle.CAMPUS_ZOOM)
                .tilt(if (is3d) MapStyle.TILT_3D else 0.0)
                .build()
            // 나침반은 직접 그린 버튼을 쓰고, 저작권 표시는 아래 카드에 모아 둔다.
            mapLibreMap.uiSettings.isCompassEnabled = false
            mapLibreMap.uiSettings.isLogoEnabled = false
            mapLibreMap.uiSettings.isAttributionEnabled = false
            // 숨김 중에 길게 눌러 고르면 경로 안내가 보이도록 UI를 다시 꺼낸다.
            mapLibreMap.addOnMapLongClickListener { point ->
                // 안내 중에는 출발·도착을 바꾸지 않는다.
                // 시트 제목에서 고르는 중이면 그 끝을 이 자리로 정한다.
                when {
                    navigating -> Unit
                    pickRole != null -> finishPick(point, null)
                    else -> { immersive.show(); search.hideResults(); pickRoutePoint(point) }
                }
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
                if (showSensors) refreshLiveSensors()
            }
        }
        mapSettings.onFriendsPicked = {
            if (it != friends.mapVisible) {
                settings.friendsOnMap = it
                friends.mapVisible = it
                mapSettings.showFriends(it)
            }
        }
        mapSettings.showFriends(friends.mapVisible)

        binding.compassButton.setOnClickListener {
            map?.animateCamera(CameraUpdateFactory.bearingTo(0.0), 400)
        }
        binding.myLocationButton.setOnClickListener { onMyLocationClicked() }
        routeSheet.onClear = { clearRoute() }
        routeSheet.onSelect = { kind -> selectRoute(kind) }
        routeSheet.onStartNavigation = { startNavigation() }
        routeSheet.onPick = { role -> onPickLabel(role) }
        // 경로 시트가 올라와 있으면 선택 카드(출발/도착)와 아래 컨트롤을 시트 위로 올린다.
        // 시트는 아래 탭의 둥근 모서리 뒤까지 내려가 있으니 그만큼은 빼고 올린다.
        routeSheet.onCover = { px ->
            val underlap = (MainTabs.SHEET_UNDERLAP_DP * resources.displayMetrics.density).toInt()
            binding.bottomContainer.translationY = -(px - underlap).coerceAtLeast(0).toFloat()
        }
        binding.navEndButton.setOnClickListener { endNavigation() }
        binding.navRerouteButton.setOnClickListener { reroute() }
        search.onClearRoute = { clearRoute() }
        search.onSelectionChanged = { open -> if (open) routeSheet.fold() else routeSheet.unfold() }
        updateViewModeButton()
        updateLayerMode()
        updateBaseMapButton()
        updateWindButton()
        updateSensors()
    }

    // 아래 정보 바가 없으니 서버 오류·관측 전 같은 문제는 짧은 알림으로 알린다.
    // 같은 문구는 다시 띄우지 않는다.
    private var lastProblem: String? = null

    private fun showProblem(text: String) {
        if (text != lastProblem) Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        lastProblem = text
    }

    // 지도 구석 ⓘ: 지도·데이터 출처 전체 (센서 탭 맨 아래와 같은 문구)
    private fun showAttribution() {
        AlertDialog.Builder(this)
            .setTitle(R.string.attribution_title)
            .setMessage(R.string.attribution)
            .setPositiveButton(android.R.string.ok, null)
            .show()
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
        legend.showHeatmap(showHeatmap)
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
        // 친구 점은 친구가 위치를 공유할 때만 있다 (없으면 늘 null).
        val friend = friends.friendAt(screen, SENSOR_TAP_DP * resources.displayMetrics.density)
        val sensor = if (friend == null) sensorAt(screen) else null
        val routeKind = if (friend == null && sensor == null) routeAt(screen) else null
        val building = if (friend == null && sensor == null && routeKind == null) buildingAt(screen) else null
        val target = when {
            friend != null -> TapTarget.FRIEND
            sensor != null -> TapTarget.SENSOR
            routeKind != null -> TapTarget.ROUTE
            building != null -> TapTarget.BUILDING
            else -> TapTarget.EMPTY
        }
        val selectionOpen = binding.selectionCard.visibility == View.VISIBLE
        when (Immersive.onMapTap(immersive.isHidden, search.isShowingResults, selectionOpen, target, navigating, pickRole != null)) {
            // 센서 점·경로 선 위라도 그 자리(건물이면 건물)를 고른다.
            MapTapAction.PICK_ROUTE_END -> finishPick(point, building ?: buildingAt(screen))
            MapTapAction.CLOSE_SEARCH_RESULTS -> search.hideResults()
            MapTapAction.CLOSE_SELECTION -> search.hideSelection()
            MapTapAction.OPEN_SENSOR -> sensorSheet.show(sensor ?: return true)
            MapTapAction.ROUTE_TO_FRIEND -> routeToFriend(friend ?: return true)
            MapTapAction.PICK_FRIEND -> routeToFriend(friend ?: return true)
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
        pinDragger = PinDragger(binding.mapView, mapLibreMap, object : PinDragger.Pins {
            override fun place(role: String): Place? = if (role == "start") routeStart else routeEnd

            override fun move(role: String, place: Place?) {
                if (role == "start") routeStart = place else routeEnd = place
                showRouteEnds()
            }

            override fun drop(role: String, screen: PointF) = finishPinDrag(role, screen)
        }).also { it.attach() }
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

    // 다음 수업 카드: 내 위치에서 그 건물(또는 지도에서 고른 곳)까지. 위치를 모르면 출발지를 고르게 한다.
    private fun routeToClass(place: Place) {
        immersive.show()
        routeStart = myLocation?.let { Place(getString(R.string.next_class_my_location), LatLng(it.latitude, it.longitude)) }
        if (routeStart == null) Toast.makeText(this, R.string.next_class_pick_start, Toast.LENGTH_LONG).show()
        routeEnd = place
        search.hideSelection()
        onRouteEndsChanged()
    }

    // ---- 친구 (선택 기능) ----

    private val friendsHost = object : FriendsFeature.Host {
        override val tab: MainTab get() = tabs.tab
        override fun hasLocationPermission() = this@MainActivity.hasLocationPermission()
        override fun requestLocationPermission() {
            shareAfterPermission = true
            locationPermissionRequest.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
        override fun startLocation() { activateLocation() }
        override fun lastLocation(): Location? = myLocation
        override fun map(): MapLibreMap? = map
        override fun layers(): MapLayers? = layers
        override fun showScreen(root: View) { tabs.friendsScreen = root }
        override fun routeToFriend(friend: Friend) {
            tabs.select(MainTab.MAP)
            this@MainActivity.routeToFriend(friend)
        }
        override fun onFriendsUpdated(friends: List<Friend>) = followFriends(friends)
    }

    // 친구 네모를 누르면 곧장 그 친구가 도착지 (출발은 내 위치, 모르면 고르게 한다).
    // 지도에서 고르는 중이면 고르던 쪽(출발지·도착지)이 그 친구가 된다. 그 끝은 친구를 따라 움직인다.
    private fun routeToFriend(friend: Friend) {
        val loc = friend.location ?: return
        val place = Place(friend.nickname, LatLng(loc.lat, loc.lon), friendId = friend.userId)
        when (pickRole) {
            RouteRole.START -> { routeStart = place; search.hideResults(); search.hideSelection(); onRouteEndsChanged() }
            RouteRole.END -> { routeEnd = place; search.hideResults(); search.hideSelection(); onRouteEndsChanged() }
            null -> routeToClass(place)
        }
    }

    /**
     * A friends poll came back: an end set on a friend (Place.friendId) moves
     * to their new spot when they moved more than FriendFollow.MIN_MOVE_M, and
     * the route is asked again (while navigating, from where I am now). A friend
     * who left or stopped sharing leaves the end where it was.
     */
    private fun followFriends(list: List<Friend>) {
        // 핀을 끄는 중에는 손가락 밑의 핀을 옮기지 않는다 (다음 갱신 때 다시 본다; 놓으면 따라가기는 끝난다).
        if (pinDragger?.isDragging == true) return
        val now = System.currentTimeMillis()
        fun moved(place: Place?): Place? {
            val id = place?.friendId ?: return null
            val loc = FriendFollow.nextPoint(id, place.point.latitude, place.point.longitude, list, now) ?: return null
            val name = list.firstOrNull { it.userId == id }?.nickname ?: place.name
            return place.copy(name = name, point = LatLng(loc.lat, loc.lon))
        }
        val start = moved(routeStart)
        val end = moved(routeEnd)
        if (start == null && end == null) return
        start?.let { routeStart = it }
        end?.let { routeEnd = it }
        showRouteEnds()
        when {
            routeStart == null || routeEnd == null -> Unit
            navigating -> if (!navArrived) reroute()
            else -> requestRoute(following = true)
        }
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

    // ---- 지도에서 고르기 (경로 시트 제목의 출발지·도착지) ----

    // 이름을 누르면 그 끝을 지도에서 고르고, 같은 이름을 다시 누르면 취소한다.
    private fun onPickLabel(role: RouteRole) {
        if (navigating) return
        val next = RoutePick.afterLabelTap(pickRole, role)
        if (next != null) {
            immersive.show()
            search.hideResults()
            search.hideSelection()
        }
        setPickRole(next)
    }

    private fun setPickRole(role: RouteRole?) {
        if (role == pickRole) return
        pickRole = role
        pickBack.isEnabled = role != null
        routeSheet.showPick(role)
    }

    // 고르는 중의 지도 탭: 건물이면 출발/도착 버튼처럼 그 건물, 아니면 길게 누르기처럼 그 자리.
    private fun finishPick(point: LatLng, building: Building?) {
        val role = pickRole ?: return
        val place = building?.let { Place(it.label, it.latLng()) } ?: Place(getString(R.string.route_map_point), point)
        if (role == RouteRole.START) routeStart = place else routeEnd = place
        search.hideResults()
        search.hideSelection()
        onRouteEndsChanged()
    }

    // 출발·도착이 다 정해지면 경로를 구하고, 하나만 있으면 나머지를 고르라고 안내한다.
    private fun onRouteEndsChanged() {
        // 어떤 길로든 끝이 바뀌면 지도에서 고르기는 끝난다.
        setPickRole(null)
        showRouteEnds()
        val start = routeStart
        val end = routeEnd
        if (start != null && end != null) {
            requestRoute()
            return
        }
        routeCall?.cancel()
        clearRouteLines()
        if (start == null && end == null) routeSheet.showEmpty() else routeSheet.showPicking(start?.name, end?.name)
    }

    // ---- 내 위치 ----

    private fun setRouteEndToMe(role: RouteRole, here: Location) {
        val place = Place(getString(R.string.next_class_my_location), LatLng(here.latitude, here.longitude))
        if (role == RouteRole.START) routeStart = place else routeEnd = place
        search.hideResults()
        search.hideSelection()
        onRouteEndsChanged()
    }

    private fun onMyLocationClicked() {
        if (navigating) {
            // 지도를 움직여 따라가기가 풀렸으면 다시 따라간다.
            followWhileNavigating()
            return
        }
        if (hasLocationPermission()) {
            feltHere.requestFlash()
            showMyLocation()
            // 지도에서 출발지·도착지를 고르는 중이면 내 위치를 그 끝으로 고른다.
            pickRole?.let { role ->
                val here = myLocation
                if (here != null) setRouteEndToMe(role, here) else pickMineRole = role
            }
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
        val url = api.url("api/wind").addQueryParameter("datetime", selectedDateTime()).build()
        windCall = api.fetchJson(
            url,
            windCall,
            onError = { layers?.wind?.clear() },
            reportErrors = false,
        ) { root ->
            if (!showWind) return@fetchJson
            layers?.wind?.show(root.toString())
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

    private var buildingsLoaded = false

    private fun requestBuildings() {
        api.fetchJson(api.url("api/buildings").build(), null) { root ->
            buildingsLoaded = true
            CampusBuildings.geoJson = root.toString()
            layers?.buildings?.show(root.toString())
            search.buildings = Places.buildings(root)
            nextClass.buildings = search.buildings
        }
    }

    private fun requestSensors() {
        api.fetchJson(api.url("api/sensors").build(), null, onError = { baseSensorsFailed = true; showSensorList() }) { root ->
            baseSensors = Places.sensors(root)
            baseSensorsFailed = false
            showSensorList()
        }
    }

    private fun liveSensorsVisible(): Boolean =
        tabs.tab == MainTab.SENSORS || (tabs.tab == MainTab.MAP && showSensors)

    // 알림(토스트)은 띄우지 않는다: 실패는 센서 탭의 한 줄로만 알린다.
    private fun refreshLiveSensors() {
        if (!inForeground) return
        liveSensorClient.fetch { result ->
            liveSensors = result
            liveSensorsFailed = result == null
            showSensorList()
        }
    }

    // 기본 목록에 실시간 값을 붙여 지도 레이어와 센서 탭에 보인다.
    private fun showSensorList() {
        sensors = LiveSensors.merge(baseSensors.orEmpty(), liveSensors)
        layers?.sensors?.show(LiveSensors.geoJson(sensors, LocalDateTime.now(SEOUL_ZONE)))
        when {
            sensors.isNotEmpty() -> sensorScreen.showCampusSensors(sensors)
            baseSensorsFailed -> sensorScreen.showCampusSensors(null)
            baseSensors != null -> sensorScreen.showCampusSensors(emptyList())
        }
        sensorScreen.showLiveStatus(liveSensorsFailed, sensors.any { it.live != null })
    }

    // 센서 탭에서 고른 센서: 지도 탭으로 와서 그 자리로 가고 정보 시트를 연다.
    private fun showSensorOnMap(site: SensorSite) {
        tabs.select(MainTab.MAP)
        immersive.show()
        if (!showSensors) {
            showSensors = true
            settings.sensors = true
            updateSensors()
        }
        map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(site.latitude, site.longitude), SELECTED_ZOOM), 700)
        sensorSheet.show(site)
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

    /** [following]: a followed friend moved; the sheet and camera stay as they are (no loading, no refit). */
    private fun requestRoute(following: Boolean = false) {
        val start = routeStart ?: return
        val end = routeEnd ?: return
        if (mapStyle == null) return
        if (!navigating && !following) routeSheet.showLoading(start.name, end.name)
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
                } else if (following && routeResult != null) {
                    Unit // 친구가 움직여 다시 구한 경로가 실패하면 앞 경로를 그대로 둔다.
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
            val sameEnds = (following || routedEnds == (start to end)) && routeResult != null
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
        setPickRole(null)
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
        } else {
            onRouteEndsChanged()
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
        setPickRole(null)
        routeCall?.cancel()
        routeStart = null
        routeEnd = null
        clearRouteLines()
        showRouteEnds()
        // 시트는 접힌 빈 상태("출발지 → 도착지")로 남는다.
        routeSheet.showEmpty()
        // 경로를 맞추느라 평평하게 했던 지도를 3D 설정대로 되돌린다.
        if (is3d) map?.animateCamera(CameraUpdateFactory.tiltTo(MapStyle.TILT_3D), 600)
    }

    private fun selectedDateTime(): String =
        dataDate.atTime(selectedMinutes / 60, selectedMinutes % 60)
            .atZone(SEOUL_ZONE)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    private fun requestShadows() {
        microclimateCall?.cancel()
        val url = api.url("api/shadows")
            .addQueryParameter("datetime", selectedDateTime())
            .addQueryParameter("lat", MapStyle.CAMPUS_CENTER.latitude.toString())
            .addQueryParameter("lon", MapStyle.CAMPUS_CENTER.longitude.toString())
            .build()
        shadowCall = api.fetchJson(url, shadowCall) { root ->
            layers?.shadows?.show(root.getJSONObject("shadows").toString())
        }
    }

    private fun requestMicroclimate() {
        shadowCall?.cancel()
        val forNow = isNow()
        val url = api.url("api/microclimate")
            .addQueryParameter("datetime", selectedDateTime())
            .build()
        microclimateCall = api.fetchJson(
            url,
            microclimateCall,
            onError = { code ->
                legend.pointAt(Double.NaN)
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
            legend.pointAt(root.getJSONObject("summary").optDouble("utci_mean", Double.NaN))
            lastProblem = null
        }
    }

    // The server answers 404 for an instant more than a few hours past its latest
    // observation, i.e. later today than has been observed.
    private fun showNotObservedYet() {
        layers?.heatmap?.setVisible(false)
        showProblem(latestObservation?.let {
            getString(R.string.not_observed_yet, it.format(HOUR_MINUTE))
        } ?: getString(R.string.not_observed_yet_unknown))
    }

    override fun onStart() {
        super.onStart()
        binding.mapView.onStart()
        if (map?.locationComponent?.isLocationComponentActivated == true) startLocationUpdates()
        inForeground = true
        // 처음 받기가 실패했으면(예: 폰이 잠든 사이 켜져 네트워크가 막혔을 때) 화면에 돌아올 때 다시 받는다.
        if (!weatherCard.hasData) requestWeather()
        if (mapStyle != null) {
            if (!buildingsLoaded) requestBuildings()
            if (baseSensors == null) requestSensors()
        }
        refreshLiveSensors()
        handler.removeCallbacks(liveSensorPoll)
        handler.postDelayed(liveSensorPoll, LIVE_SENSOR_REFRESH_MS)
        friends.onStart()
    }
    override fun onResume() { super.onResume(); binding.mapView.onResume() }
    override fun onPause() { binding.mapView.onPause(); super.onPause() }
    override fun onStop() {
        inForeground = false
        friends.onStop()
        handler.removeCallbacks(liveSensorPoll)
        liveSensorClient.cancel()
        stopLocationUpdates()
        binding.mapView.onStop()
        super.onStop()
    }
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
        mapSettingsDialog.dismiss()
        feltHere.dispose()
        sensorScreen.dispose()
        timetable.dispose()
        friends.dispose()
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
        private val SEOUL_ZONE = ZoneId.of("Asia/Seoul")
        private val HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm")
        private const val SELECTED_ZOOM = 17.5
        private const val LIVE_SENSOR_REFRESH_MS = 60_000L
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
