package kr.ac.cbnu.campusshade

import android.graphics.Color
import org.maplibre.android.geometry.LatLng

object MapStyle {
    // 처음 열 때의 캠퍼스 화면 (지도 탭과 시간표의 '지도에서 고르기')
    val CAMPUS_CENTER = LatLng(36.6282, 127.4567)
    const val CAMPUS_ZOOM = 16.2

    const val BASE_STYLE_URL = "https://tiles.openfreemap.org/styles/bright"
    const val BUILDING_SOURCE = "campus-buildings"
    const val BUILDING_LAYER = "campus-buildings-extrusion"
    const val SHADOW_SOURCE = "campus-shadows"
    const val SHADOW_LAYER = "campus-shadows-fill"
    const val HEATMAP_SOURCE = "campus-utci"
    const val HEATMAP_LAYER = "campus-utci-raster"
    const val SATELLITE_SOURCE = "vworld-satellite"
    const val SATELLITE_LAYER = "vworld-satellite-raster"
    // 서버가 캠퍼스 주변의 이 범위만 VWorld에서 받아 준다 (/api/tiles/satellite).
    const val SATELLITE_MIN_ZOOM = 10f
    const val SATELLITE_MAX_ZOOM = 19f
    const val ROUTE_SOURCE = "walk-routes"
    const val ROUTE_CASING_LAYER = "walk-routes-casing"
    const val ROUTE_LAYER = "walk-routes-line"
    const val ROUTE_POINT_SOURCE = "walk-route-ends"
    const val ROUTE_POINT_LAYER = "walk-route-ends-circle"
    // 경로마다 제 색(경로 카드의 색 점과 같은 색, RouteStyle.colorOf)의 실선: 고른 경로는 위에 진하게,
    // 햇빛 구간만 주황 (경로 시트의 막대와 같은 색), 나머지는 가늘고 옅게.
    const val ROUTE_OTHER_LAYER = "walk-routes-other"
    const val ROUTE_SUN_SOURCE = "walk-routes-sun"
    const val ROUTE_SUN_LAYER = "walk-routes-sun-line"
    const val ROUTE_BUBBLE_SOURCE = "walk-routes-bubble"
    const val ROUTE_BUBBLE_LAYER = "walk-routes-bubble-symbol"
    const val ROUTE_BUBBLE_IMAGE = "walk-routes-bubble-image"
    // 위성사진(어두운 녹색·회색) 위에서도 보이고, 햇빛 주황·출발 초록·도착 빨강과 겹치지 않는 색
    const val routeShortestColor: Int = 0xFF2563EB.toInt() // 파랑
    const val routeBalancedColor: Int = 0xFF9333EA.toInt() // 보라
    const val routeCoolestColor: Int = 0xFF06B6D4.toInt() // 청록 (그늘길)
    const val routeSunnyColor: Int = 0xFFDB2777.toInt() // 자홍 (추울 때의 햇볕길)
    val routeSunColor: Int = Color.rgb(245, 158, 11)
    val routeStartColor: Int = Color.rgb(22, 163, 74)
    val routeEndColor: Int = Color.rgb(220, 38, 38)
    const val SENSOR_SOURCE = "campus-sensors"
    const val SENSOR_LAYER = "campus-sensors-circle"
    const val SENSOR_LABEL_LAYER = "campus-sensors-label"

    val buildingFillColor: Int = Color.rgb(214, 137, 60)
    // 높이 정보가 없어 그림자를 계산하지 않는 건물
    val unknownHeightFillColor: Int = Color.rgb(176, 176, 176)
    val shadowFillColor: Int = Color.rgb(51, 65, 85)
    const val BUILDING_OPACITY = 0.9f
    const val UNKNOWN_HEIGHT_M = 3f
    const val SHADOW_OPACITY = 0.58f
    const val HEATMAP_OPACITY = 0.78f
    // 위성사진 위에서는 나무·지붕이 비쳐 보이도록 더 투명하게
    const val HEATMAP_OPACITY_ON_SATELLITE = 0.6f

    // 환경 센서 위치: 히트맵의 따뜻한 색과 겹치지 않는 남색 점
    val sensorColor: Int = Color.rgb(37, 99, 235)
    /** A sensor label whose live value is an old one (fresh=false). */
    val sensorStaleColor: Int = Color.rgb(154, 160, 166)
    const val SENSOR_RADIUS = 7f
    // 친구 위치(선택 기능, friends/): 센서 남색·경로 색·출발 초록과 다른 짙은 청록 작은 네모 + 흰 테두리
    const val FRIEND_SOURCE = "friends"
    const val FRIEND_LAYER = "friends-square"
    const val FRIEND_IMAGE = "friend-square"
    const val FRIEND_LABEL_LAYER = "friends-label"
    val friendColor: Int = Color.rgb(15, 118, 110)
    const val SENSOR_STROKE_WIDTH = 2f
    // 기본 지도(openfreemap bright)에 있는 글꼴이어야 라벨이 그려진다.
    val labelFont = arrayOf("Noto Sans Bold")

    // 바람 화살표: 히트맵 색과 섞이지 않게 무채색(짙은 회색 + 흰 테두리)
    const val WIND_SOURCE = "campus-wind"
    const val WIND_LAYER = "campus-wind-arrows"
    const val WIND_ARROW_IMAGE = "wind-arrow"

    const val TILT_3D = 55.0
}
