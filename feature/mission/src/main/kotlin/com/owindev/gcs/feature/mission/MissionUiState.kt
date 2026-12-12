package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteEditing.end
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home

/**
 * The route being edited (REQ-061), with the active vehicle's home to draw it around, `null` until the vehicle sent
 * one. [selected] is an index into the route's items; [full] says the last add was refused by the item cap; [refused]
 * are the selected item's fields out of their limits when they were applied.
 */
data class MissionUiState(
    val route: Route = RouteEditing.newRoute(),
    val home: Home? = null,
    val selected: Int? = null,
    val full: Boolean = false,
    val refused: Set<ItemField> = emptySet(),
) {
    val waypointCount: Int get() = route.items.count { it is RouteItem.Waypoint }
    val end: RouteEnd? get() = route.end
    val canDelete: Boolean get() = selected?.let { route.items.getOrNull(it) } is RouteItem.Waypoint
}

/** What the map slot gets: the route to draw and the operator's gestures on it, as map positions and item indices. */
class RouteMapState(val route: Route, val home: Home?, val selected: Int?)

class RouteMapActions(
    val onTap: (latitude: Double, longitude: Double) -> Unit,
    val onSelect: (item: Int) -> Unit,
    val onMove: (item: Int, latitude: Double, longitude: Double) -> Unit,
)
