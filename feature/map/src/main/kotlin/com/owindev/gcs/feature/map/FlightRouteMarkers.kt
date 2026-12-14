package com.owindev.gcs.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.designsystem.time.elapsedText
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteLimits
import kotlin.time.Duration
import org.maplibre.compose.overlay.MapOverlayScope

/**
 * The flight route's waypoints, numbered as on the editor's map, marked by [progress]: the current one larger and
 * filled, the completed ones with a "✓", all grey once stale, with the age under the current one or, with none, the
 * last completed one, so it is never told by colour alone. They only show: nothing on them can be tapped.
 */
@Composable
internal fun MapOverlayScope.FlightRouteMarkers(route: Route, progress: MapProgress?) {
    var number = 0
    val waypoints = route.items.mapIndexedNotNull { item, routeItem ->
        (routeItem as? RouteItem.Waypoint)?.let { FlightWaypoint(++number, it, markOf(item, progress)) }
    }
    val aged = agedWaypoint(waypoints.map { it.mark })
    // The current one last, so it is never under another.
    waypoints.sortedBy { it.mark == WaypointMark.CURRENT }.forEach {
        FlightWaypointMarker(it, staleAge = progress?.staleAge, showsAge = it.number - 1 == aged)
    }
}

/** Which of [marks] shows the age of a stale progress: a route on its RTL or land has no current waypoint. */
internal fun agedWaypoint(marks: List<WaypointMark>): Int = marks.indexOf(WaypointMark.CURRENT)
    .takeIf { it >= 0 } ?: marks.lastIndexOf(WaypointMark.COMPLETED)

/** How a waypoint stands: [item] is its index in the route, which the vehicle holds after home. */
internal fun markOf(item: Int, progress: MapProgress?): WaypointMark = when {
    progress == null -> WaypointMark.AHEAD
    item + 1 == progress.current -> WaypointMark.CURRENT
    item + 1 < progress.current -> WaypointMark.COMPLETED
    else -> WaypointMark.AHEAD
}

internal enum class WaypointMark { AHEAD, CURRENT, COMPLETED }

private class FlightWaypoint(val number: Int, val waypoint: RouteItem.Waypoint, val mark: WaypointMark)

@Composable
private fun MapOverlayScope.FlightWaypointMarker(waypoint: FlightWaypoint, staleAge: Duration?, showsAge: Boolean) {
    val mark = waypoint.mark
    val age = staleAge?.takeIf { mark != WaypointMark.AHEAD }?.let {
        stringResource(R.string.map_age, elapsedText(it))
    }
    val position = waypoint.waypoint.toPosition()
    val accent = if (age == null) MaterialTheme.colorScheme.primary else GcsTheme.colors.stale
    val current = mark == WaypointMark.CURRENT
    val description = waypointDescription(waypoint, age)
    Surface(
        modifier = Modifier
            .placedAt(position)
            .size(if (current) CURRENT_WAYPOINT_SIZE else WAYPOINT_SIZE)
            .semantics(mergeDescendants = true) { contentDescription = description },
        shape = CircleShape,
        color = if (current) accent else MaterialTheme.colorScheme.surface,
        border = BorderStroke(width = WAYPOINT_BORDER, color = accent),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = if (mark == WaypointMark.COMPLETED) "${waypoint.number}✓" else "${waypoint.number}",
                style = MaterialTheme.typography.titleSmall,
                color = if (current) MaterialTheme.colorScheme.surface else accent,
            )
        }
    }
    if (showsAge && age != null) {
        MarkerLabel(
            text = age,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .placedAt(position, alignment = Alignment.TopCenter)
                .padding(top = (if (current) CURRENT_WAYPOINT_SIZE else WAYPOINT_SIZE) / 2),
        )
    }
}

@Composable
private fun waypointDescription(waypoint: FlightWaypoint, age: String?): String {
    val locale = LocalConfiguration.current.locales[0]
    val altitude = decimalText(waypoint.waypoint.altitudeMetres, RouteLimits.ALTITUDE_DECIMALS, locale)
    val measures = stringResource(R.string.map_waypoint, waypoint.number, altitude)
    val marked = when (waypoint.mark) {
        WaypointMark.AHEAD -> measures
        WaypointMark.CURRENT -> stringResource(R.string.map_waypoint_current, measures)
        WaypointMark.COMPLETED -> stringResource(R.string.map_waypoint_completed, measures)
    }
    return if (age == null) marked else "$marked, $age"
}

private val CURRENT_WAYPOINT_SIZE = 40.dp
