package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.geo.LocalPlane
import com.owindev.gcs.core.domain.route.RouteItem.Waypoint
import com.owindev.gcs.core.domain.telemetry.Home

/**
 * The length in m of the leg into each item of the route, in item order (REQ-061): from the previous waypoint, or from
 * [home] into the first one. `null` where there is none to measure: a take off, an end, and the first waypoint while
 * home is unknown.
 *
 * It measures as [RouteValidator] does, on the positions the upload sends, so both agree. The plane is within 4 cm of
 * the WGS84 geodesic up to 10 km (`tools/geo/route_reference.py`); longer legs are not to be shown as measured.
 */
fun Route.legMetres(home: Home?): List<Double?> {
    var from = home?.let { it.latitude to it.longitude }
    return items.map { item ->
        if (item !is Waypoint) return@map null
        val to = item.latitudeE7 / Waypoint.DEGREES_E7 to item.longitudeE7 / Waypoint.DEGREES_E7
        from?.let { LocalPlane.distance(it.first, it.second, to.first, to.second) }.also { from = to }
    }
}
