package com.owindev.gcs.data.route.db

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute

internal fun routeRow(name: RouteName, route: Route, id: Long = 0) = RouteEntity(
    id = id,
    name = name.text,
    geofenceRadiusMetres = route.geofenceRadiusMetres,
)

/** The items of [route] as rows, numbered from 0; the DAO sets their route id. */
internal fun itemRows(route: Route): List<RouteItemEntity> = route.items.mapIndexed { seq, item ->
    when (item) {
        is RouteItem.TakeOff -> RouteItemEntity(
            routeId = 0,
            seq = seq,
            kind = KIND_TAKE_OFF,
            altitudeMetres = item.altitudeMetres,
        )

        is RouteItem.Waypoint -> RouteItemEntity(
            routeId = 0,
            seq = seq,
            kind = KIND_WAYPOINT,
            latitude = item.latitude,
            longitude = item.longitude,
            altitudeMetres = item.altitudeMetres,
            holdSeconds = item.holdSeconds,
        )

        RouteItem.ReturnToLaunch -> RouteItemEntity(routeId = 0, seq = seq, kind = KIND_RETURN_TO_LAUNCH)

        RouteItem.Land -> RouteItemEntity(routeId = 0, seq = seq, kind = KIND_LAND)
    }
}

/**
 * The saved route these rows hold, or null when they cannot make one whole: a name [RouteName] refuses, a radius
 * [Route] refuses, an item of an unknown kind or without a value its kind needs, or `seq` not running 0, 1, 2… A
 * route is never returned with items missing.
 */
internal fun RouteWithItems.toSavedRoute(): SavedRoute? {
    val name = RouteName.of(route.name)
    val routeItems = readItems()
    val radius = route.geofenceRadiusMetres
    return if (name != null && routeItems != null && radius.isRadius()) {
        SavedRoute(RouteId(route.id), name, Route(routeItems, radius))
    } else {
        null
    }
}

/** The items in `seq` order, or null when `seq` does not run 0, 1, 2… or one item cannot be read. */
private fun RouteWithItems.readItems(): List<RouteItem>? {
    val ordered = items.sortedBy { it.seq }
    val read = ordered.mapNotNull { it.toRouteItem() }
    val numbered = ordered.map { it.seq } == ordered.indices.toList()
    return read.takeIf { numbered && it.size == ordered.size }
}

/** What [Route] accepts, checked here so a stored value it refuses drops the route instead of throwing. */
private fun Double.isRadius(): Boolean = isFinite() && this > 0.0

private fun RouteItemEntity.toRouteItem(): RouteItem? = when (kind) {
    KIND_TAKE_OFF -> altitudeMetres?.let(RouteItem::TakeOff)
    KIND_WAYPOINT -> toWaypoint()
    KIND_RETURN_TO_LAUNCH -> RouteItem.ReturnToLaunch
    KIND_LAND -> RouteItem.Land
    else -> null
}

private fun RouteItemEntity.toWaypoint(): RouteItem.Waypoint? {
    val position = if (latitude != null && longitude != null) latitude to longitude else null
    return if (position != null && altitudeMetres != null && holdSeconds != null) {
        RouteItem.Waypoint(position.first, position.second, altitudeMetres, holdSeconds)
    } else {
        null
    }
}

/** Stored names of the item kinds: text, so a reordered enum or a renamed class never changes a stored route. */
private const val KIND_TAKE_OFF = "TAKE_OFF"
private const val KIND_WAYPOINT = "WAYPOINT"
private const val KIND_RETURN_TO_LAUNCH = "RETURN_TO_LAUNCH"
private const val KIND_LAND = "LAND"
