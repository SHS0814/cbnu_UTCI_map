package kr.ac.cbnu.campusshade.timetable

import android.app.Activity
import kr.ac.cbnu.campusshade.ApiClient
import kr.ac.cbnu.campusshade.Building
import kr.ac.cbnu.campusshade.Places

/**
 * The searchable buildings for the timetable screen: the list the map already
 * loaded from /api/buildings, or loaded here when the timetable opens first.
 */
object CampusBuildings {
    @Volatile
    var list: List<Building> = emptyList()

    /** The /api/buildings response itself (the outlines), for the map picker's building layer. */
    @Volatile
    var geoJson: String? = null

    /**
     * Calls [onLoaded] with the buildings, asking the API only when none are known
     * yet; with an empty list when that fails.
     */
    fun load(activity: Activity, onLoaded: (List<Building>) -> Unit) {
        if (list.isNotEmpty() && geoJson != null) { onLoaded(list); return }
        val api = ApiClient(activity) { }
        api.fetchJson(api.url("api/buildings").build(), null, onError = { onLoaded(list) }, reportErrors = false) { root ->
            geoJson = root.toString()
            list = Places.buildings(root)
            onLoaded(list)
        }
    }
}
