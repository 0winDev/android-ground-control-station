package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointMoved
import kotlin.math.floor

/**
 * An item's values as the operator types them (REQ-061). Each is refused as [RouteEdit.OutOfRange] outside REQ-055's
 * limits, NaN included, and never changed to fit; [RouteValidator] still judges the whole route.
 */
object RouteItemEditing {

    const val MAX_LATITUDE = 90.0
    const val MAX_LONGITUDE = 180.0

    /** MISSION_ITEM_INT's step, 1e-7 degrees. */
    const val DEGREE_DECIMALS = 7

    /** Sets the altitude above home of the take off or the waypoint at [item]. */
    fun Route.withAltitude(item: Int, metres: Double): RouteEdit {
        val changed = when (val current = items.getOrNull(item)) {
            is RouteItem.TakeOff -> current.copy(altitudeMetres = metres)
            is RouteItem.Waypoint -> current.copy(altitudeMetres = metres)
            RouteItem.ReturnToLaunch, RouteItem.Land, null -> return RouteEdit.NotAWaypoint
        }
        return if (metres in RouteLimits.MIN_ALTITUDE_METRES..RouteLimits.MAX_ALTITUDE_METRES) {
            withItem(item, changed)
        } else {
            RouteEdit.OutOfRange
        }
    }

    /** Sets the hold of the waypoint at [item], in whole seconds: ArduCopter would cut a fraction. */
    fun Route.withHold(item: Int, seconds: Double): RouteEdit {
        val waypoint = items.getOrNull(item) as? RouteItem.Waypoint ?: return RouteEdit.NotAWaypoint
        return if (seconds in 0.0..RouteLimits.MAX_HOLD_SECONDS && seconds == floor(seconds)) {
            withItem(item, waypoint.copy(holdSeconds = seconds))
        } else {
            RouteEdit.OutOfRange
        }
    }

    /** Sets the latitude of the waypoint at [item], south negative. */
    fun Route.withLatitude(item: Int, degrees: Double): RouteEdit {
        val waypoint = items.getOrNull(item) as? RouteItem.Waypoint ?: return RouteEdit.NotAWaypoint
        return if (degrees in -MAX_LATITUDE..MAX_LATITUDE) {
            withWaypointMoved(item, degrees, waypoint.longitude)
        } else {
            RouteEdit.OutOfRange
        }
    }

    /** Sets the longitude of the waypoint at [item], west negative: unlike a map's, one past ±180° is a mistake. */
    fun Route.withLongitude(item: Int, degrees: Double): RouteEdit {
        val waypoint = items.getOrNull(item) as? RouteItem.Waypoint ?: return RouteEdit.NotAWaypoint
        return if (degrees in -MAX_LONGITUDE..MAX_LONGITUDE) {
            withWaypointMoved(item, waypoint.latitude, degrees)
        } else {
            RouteEdit.OutOfRange
        }
    }

    private fun Route.withItem(index: Int, item: RouteItem): RouteEdit =
        RouteEdit.Edited(copy(items = items.toMutableList().apply { set(index, item) }), index)
}
