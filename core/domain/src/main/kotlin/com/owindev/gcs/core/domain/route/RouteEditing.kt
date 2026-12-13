package com.owindev.gcs.core.domain.route

/** The action a route ends with, chosen by the operator. */
enum class RouteEnd(val item: RouteItem) {
    RETURN_TO_LAUNCH(RouteItem.ReturnToLaunch),
    LAND(RouteItem.Land),
}

/** The result of an edit: the edited route with the index of the item it touched, or why it was refused. */
sealed interface RouteEdit {

    data class Edited(val route: Route, val item: Int) : RouteEdit

    /** The route already holds [RouteLimits.MAX_ITEMS] items. */
    data object Full : RouteEdit

    /** The index names no waypoint, nor a take off where the edit is its altitude: the rest have no such value. */
    data object NotAWaypoint : RouteEdit

    /** A latitude outside ±90° or a coordinate that is not finite. */
    data object InvalidPosition : RouteEdit

    /** A typed value outside what the item may hold; nothing is clamped or cut to fit. */
    data object OutOfRange : RouteEdit
}

/**
 * The editor's changes to a [Route] (REQ-061). They keep a take off first and an end last, so every route edited from
 * [newRoute] keeps REQ-055's order; altitudes and holds are judged by [RouteValidator], not here.
 */
object RouteEditing {

    /** REQ-044's default take off altitude. */
    const val TAKE_OFF_ALTITUDE_METRES = 10.0

    /**
     * A first waypoint's altitude: well above the take off and inside [RouteLimits.MAX_ALTITUDE_METRES]; later ones
     * take the previous waypoint's, so a line of taps stays level.
     */
    const val FIRST_WAYPOINT_ALTITUDE_METRES = 30.0

    const val DEFAULT_HOLD_SECONDS = 0.0

    private const val MAX_LATITUDE = 90.0
    private const val HALF_TURN = 180.0
    private const val FULL_TURN = 360.0

    /** A take off and a return to launch, inside the default geofence. */
    fun newRoute(): Route = Route(
        items = listOf(RouteItem.TakeOff(TAKE_OFF_ALTITUDE_METRES), RouteEnd.RETURN_TO_LAUNCH.item),
    )

    /** Adds a waypoint at a map position before the route's end, at the previous waypoint's altitude. */
    fun Route.withWaypointAdded(latitude: Double, longitude: Double): RouteEdit {
        val position = positionOf(latitude, longitude)
        return when {
            items.size >= RouteLimits.MAX_ITEMS -> RouteEdit.Full

            position == null -> RouteEdit.InvalidPosition

            else -> {
                val altitude = items.filterIsInstance<RouteItem.Waypoint>().lastOrNull()?.altitudeMetres
                    ?: FIRST_WAYPOINT_ALTITUDE_METRES
                val index = if (items.lastOrNull().isEnd()) items.lastIndex else items.size
                val waypoint = RouteItem.Waypoint(position.latitude, position.longitude, altitude, DEFAULT_HOLD_SECONDS)
                RouteEdit.Edited(copy(items = items.toMutableList().apply { add(index, waypoint) }), index)
            }
        }
    }

    /** Moves the waypoint at [item] to a map position, keeping its altitude and hold. */
    fun Route.withWaypointMoved(item: Int, latitude: Double, longitude: Double): RouteEdit {
        val waypoint = items.getOrNull(item) as? RouteItem.Waypoint
        val position = positionOf(latitude, longitude)
        return when {
            waypoint == null -> RouteEdit.NotAWaypoint

            position == null -> RouteEdit.InvalidPosition

            else -> {
                val moved = waypoint.copy(latitude = position.latitude, longitude = position.longitude)
                RouteEdit.Edited(copy(items = items.toMutableList().apply { set(item, moved) }), item)
            }
        }
    }

    /** Deletes the waypoint at [item]. */
    fun Route.withWaypointDeleted(item: Int): RouteEdit = if (items.getOrNull(item) is RouteItem.Waypoint) {
        RouteEdit.Edited(copy(items = items.toMutableList().apply { removeAt(item) }), item)
    } else {
        RouteEdit.NotAWaypoint
    }

    /** Ends the route with [end], in place of its current end or after its last item. */
    fun Route.withEnd(end: RouteEnd): RouteEdit = when {
        items.lastOrNull().isEnd() -> RouteEdit.Edited(copy(items = items.dropLast(1) + end.item), items.lastIndex)
        items.size >= RouteLimits.MAX_ITEMS -> RouteEdit.Full
        else -> RouteEdit.Edited(copy(items = items + end.item), items.size)
    }

    /** The route with its geofence at [metres] from home, or `null` outside REQ-055's limits, NaN included. */
    fun Route.withGeofenceRadius(metres: Double): Route? =
        if (metres > 0.0 && metres <= RouteLimits.MAX_GEOFENCE_RADIUS_METRES) {
            copy(geofenceRadiusMetres = metres)
        } else {
            null
        }

    /** The end the route has, `null` if its last item is not one. */
    val Route.end: RouteEnd? get() = RouteEnd.entries.firstOrNull { it.item == items.lastOrNull() }

    private fun RouteItem?.isEnd(): Boolean = this == RouteItem.ReturnToLaunch || this == RouteItem.Land

    /** A map can give a longitude in another copy of the world: it is brought back to [-180°, 180°). */
    private fun positionOf(latitude: Double, longitude: Double): Position? = when {
        latitude !in -MAX_LATITUDE..MAX_LATITUDE || !longitude.isFinite() -> null
        longitude >= -HALF_TURN && longitude < HALF_TURN -> Position(latitude, longitude)
        else -> Position(latitude, ((longitude + HALF_TURN) % FULL_TURN + FULL_TURN) % FULL_TURN - HALF_TURN)
    }

    private class Position(val latitude: Double, val longitude: Double)
}
