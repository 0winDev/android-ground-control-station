package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteEditing.end
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.telemetry.Home

/**
 * The route being edited (REQ-061), with the active vehicle's home to draw it around, `null` until the vehicle sent
 * one; [homeNote] says why the route cannot be judged on that home, and [violations] what is wrong with the route when
 * it can (REQ-055). [selected] is an index into the route's items; [full] says the last add was refused by the item
 * cap; [refused] are the selected item's fields out of their limits when they were applied. [saved]
 * is what the storage was last given, `null` before the first save or once deleted; [saveFailed] says the last attempt
 * kept nothing. [session] changes when another route is put in the editor, even the same one opened again.
 */
data class MissionUiState(
    val route: Route = RouteEditing.newRoute(),
    val home: Home? = null,
    val homeNote: HomeNote? = HomeNote.UNKNOWN,
    val violations: List<RouteViolation> = emptyList(),
    val selected: Int? = null,
    val full: Boolean = false,
    val refused: Set<ItemField> = emptySet(),
    val name: RouteName? = null,
    val saved: SavedRoute? = null,
    val saveFailed: Boolean = false,
    val session: Int = 0,
) {
    /** Whether a process death would lose something; a new route nobody touched has nothing to lose. */
    val unsaved: Boolean
        get() = name != saved?.name || route != (saved?.route ?: RouteEditing.newRoute())

    val waypointCount: Int get() = route.items.count { it is RouteItem.Waypoint }
    val end: RouteEnd? get() = route.end
    val canDelete: Boolean get() = selected?.let { route.items.getOrNull(it) } is RouteItem.Waypoint
}

/**
 * What the map slot gets: the route to draw, whose [session] changes when it is another one, with its [violations], and
 * the operator's gestures on it, as map positions and item indices.
 */
class RouteMapState(
    val route: Route,
    val home: Home?,
    val selected: Int?,
    val session: Int,
    val violations: List<RouteViolation>,
)

class RouteMapActions(
    val onTap: (latitude: Double, longitude: Double) -> Unit,
    val onSelect: (item: Int) -> Unit,
    val onMove: (item: Int, latitude: Double, longitude: Double) -> Unit,
)
