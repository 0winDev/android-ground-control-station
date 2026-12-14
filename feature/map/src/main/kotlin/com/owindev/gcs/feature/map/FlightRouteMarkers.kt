package com.owindev.gcs.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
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
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteLimits
import org.maplibre.compose.overlay.MapOverlayScope

/** The flight route's waypoints, numbered as on the editor's map. They only show: nothing on them can be tapped. */
@Composable
internal fun MapOverlayScope.FlightRouteMarkers(route: Route) {
    route.items.filterIsInstance<RouteItem.Waypoint>().forEachIndexed { index, waypoint ->
        FlightWaypointMarker(
            number = index + 1,
            altitudeMetres = waypoint.altitudeMetres,
            modifier = Modifier.placedAt(waypoint.toPosition()),
        )
    }
}

@Composable
private fun FlightWaypointMarker(number: Int, altitudeMetres: Double, modifier: Modifier = Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val altitude = decimalText(altitudeMetres, RouteLimits.ALTITUDE_DECIMALS, locale)
    val description = stringResource(R.string.map_waypoint, number, altitude)
    Surface(
        modifier = modifier
            .size(WAYPOINT_SIZE)
            .semantics(mergeDescendants = true) { contentDescription = description },
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(width = WAYPOINT_BORDER, color = MaterialTheme.colorScheme.primary),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = "$number",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
