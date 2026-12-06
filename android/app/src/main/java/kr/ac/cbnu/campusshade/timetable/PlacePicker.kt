package kr.ac.cbnu.campusshade.timetable

import android.app.Dialog
import android.graphics.PointF
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.MapStyle
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.DialogPlacePickerBinding
import kr.ac.cbnu.campusshade.map.BuildingLayer
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style

/**
 * '지도에서 고르기': a full-screen map of its own (the 지도 tab and the entry
 * editor stay as they are) with a pin fixed at the centre. Dragging the map or
 * tapping a spot moves the place under the pin; the card names the campus
 * building there, else '선택한 위치'. '이 위치로' calls [onPicked] with that
 * building (or null) and the pin's point.
 *
 * Flat (tilt 0) with the same base map, campus camera and building outlines as
 * the 지도 tab, so a tap lands where it looks. [start] centres it on the
 * entry's current place.
 */
class PlacePicker(
    private val activity: AppCompatActivity,
    private val start: LatLng?,
    private val onPicked: (Building?, LatLng) -> Unit,
) : DefaultLifecycleObserver {
    private val b = DialogPlacePickerBinding.inflate(activity.layoutInflater)
    private val dialog = Dialog(activity, R.style.Theme_CampusShade)
    private var map: MapLibreMap? = null
    private var buildingLayer: BuildingLayer? = null
    private var picked: Building? = null
    private var closed = false

    fun show() {
        val mapView = b.pickerMap
        mapView.onCreate(null)
        dialog.setContentView(b.root)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.setOnDismissListener { close() }
        b.pickerCancel.setOnClickListener { dialog.dismiss() }
        b.pickerConfirm.setOnClickListener {
            val target = map?.cameraPosition?.target ?: return@setOnClickListener
            onPicked(picked, LatLng(target.latitude, target.longitude))
            dialog.dismiss()
        }
        mapView.getMapAsync { m ->
            if (closed) return@getMapAsync
            map = m
            m.cameraPosition = CameraPosition.Builder()
                .target(start ?: MapStyle.CAMPUS_CENTER)
                .zoom(if (start != null) PICKED_ZOOM else MapStyle.CAMPUS_ZOOM)
                .tilt(0.0)
                .build()
            m.uiSettings.isCompassEnabled = false
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isAttributionEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.addOnMapClickListener { point -> m.animateCamera(CameraUpdateFactory.newLatLng(point), 300); true }
            m.addOnCameraIdleListener { updatePlace() }
            m.setStyle(Style.Builder().fromUri(MapStyle.BASE_STYLE_URL)) { style ->
                if (closed) return@setStyle
                val layer = BuildingLayer(style)
                buildingLayer = layer
                CampusBuildings.load(activity) {
                    if (closed) return@load
                    CampusBuildings.geoJson?.let(layer::show)
                }
            }
        }
        // 건물 모양이 그려진 뒤에 다시 맞춰 본다.
        mapView.addOnDidBecomeIdleListener { updatePlace() }
        // 화면이 이미 열려 있으면 여기서 바로 onStart·onResume이 불린다.
        activity.lifecycle.addObserver(this)
        dialog.show()
    }

    // 핀 끝(지도 한가운데)에 있는 건물
    private fun updatePlace() {
        val m = map ?: return
        val layer = buildingLayer
        val mapView = b.pickerMap
        val centre = PointF(mapView.width / 2f, mapView.height / 2f)
        picked = layer?.buildingAt(m, centre, CampusBuildings.list)
        b.pickerPlace.text = picked?.label ?: activity.getString(R.string.place_picker_point)
    }

    override fun onStart(owner: LifecycleOwner) { if (!closed) b.pickerMap.onStart() }
    override fun onResume(owner: LifecycleOwner) { if (!closed) b.pickerMap.onResume() }
    override fun onPause(owner: LifecycleOwner) { if (!closed) b.pickerMap.onPause() }
    override fun onStop(owner: LifecycleOwner) { if (!closed) b.pickerMap.onStop() }
    override fun onDestroy(owner: LifecycleOwner) { if (dialog.isShowing) dialog.dismiss() else close() }

    private fun close() {
        if (closed) return
        closed = true
        activity.lifecycle.removeObserver(this)
        map = null
        buildingLayer = null
        val mapView = b.pickerMap
        mapView.onPause()
        mapView.onStop()
        mapView.onDestroy()
    }

    private companion object {
        const val PICKED_ZOOM = 17.5
    }
}
