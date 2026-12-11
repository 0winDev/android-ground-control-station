package com.owindev.gcs.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.geo.GeoCircle
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import kotlin.math.roundToInt
import org.maplibre.compose.camera.CameraPosition
import org.maplibre.compose.camera.CameraUpdate
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.LineJoin
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.interaction.MapInteractions
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.map.MaplibreMap
import org.maplibre.compose.map.rememberMapState
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.compose.util.MaplibreComposable
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.Position

/**
 * A route to edit on the map (REQ-061): home, the route's geofence circle around it (REQ-055), the legs from home
 * through each waypoint, and the waypoints, numbered in order. A tap on the map is [onTap] at that position and a
 * tap on a waypoint is [onSelect] with its index in the route's items. The camera centres once on home, or on the
 * first waypoint while home is unknown.
 */
// Without @UiComposable the compiler infers MapLibre's own applier from the map content, and callers cannot use it.
@Composable
@UiComposable
fun RouteEditMap(
    route: Route,
    home: Home?,
    selected: Int?,
    onTap: (latitude: Double, longitude: Double) -> Unit,
    onSelect: (item: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val start = rememberMapStyleStart()
    val legColor = MaterialTheme.colorScheme.primary
    val geofenceColor = GcsTheme.colors.caution
    val mapState = rememberMapState(
        baseStyle = start.style,
        initialCameraPosition = CameraPosition(zoom = WORLD_ZOOM),
    ) {
        RouteLayers(route = route, home = home, legColor = legColor, geofenceColor = geofenceColor)
    }
    start.Follow(mapState)
    val centre = home?.let { Position(longitude = it.longitude, latitude = it.latitude) }
        ?: route.items.firstNotNullOfOrNull { (it as? RouteItem.Waypoint)?.toPosition() }
    var centred by remember { mutableStateOf(false) }
    LaunchedEffect(mapState, centre != null) {
        if (centred || centre == null) return@LaunchedEffect
        mapState.awaitViewport()
        mapState.animateCamera(CameraUpdate(center = centre, zoom = ROUTE_ZOOM))
        centred = true
    }
    val currentOnTap by rememberUpdatedState(onTap)
    val interactions = remember {
        MapInteractions {
            callbacks {
                click {
                    onUnhandled { event ->
                        event.position?.let { currentOnTap(it.latitude, it.longitude) }
                        ClickResult.Consume
                    }
                }
            }
        }
    }
    MaplibreMap(
        modifier = modifier,
        state = mapState,
        interactions = interactions,
        overlay = {
            home?.let {
                HomeMarker(modifier = Modifier.placedAt(Position(longitude = it.longitude, latitude = it.latitude)))
            }
            var number = 0
            route.items.forEachIndexed { item, routeItem ->
                if (routeItem !is RouteItem.Waypoint) return@forEachIndexed
                number += 1
                WaypointMarker(
                    number = number,
                    altitudeMetres = routeItem.altitudeMetres,
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    modifier = Modifier.placedAt(routeItem.toPosition()),
                )
            }
            MapControls(
                mapState = mapState,
                vehicle = null,
                insets = PaddingValues(0.dp),
                onRecenter = null,
                onBottomCoverChange = {},
            )
        },
    )
}

/** The geofence circle, dashed, under the legs from home through each waypoint. */
@Composable
@MaplibreComposable
private fun RouteLayers(route: Route, home: Home?, legColor: Color, geofenceColor: Color) {
    val circle = home?.let { GeoCircle.around(it.latitude, it.longitude, route.geofenceRadiusMetres) }.orEmpty()
    val waypoints = route.items.filterIsInstance<RouteItem.Waypoint>().map { it.toPosition() }
    val legs = listOfNotNull(home?.let { Position(longitude = it.longitude, latitude = it.latitude) }) + waypoints
    LineLayer(
        id = "route-geofence",
        source = rememberGeoJsonSource(
            GeoJsonData.Features(MultiLineString(lineOf(circle.map { Position(it.longitude, it.latitude) }))),
        ),
        color = const(geofenceColor),
        width = const(GEOFENCE_WIDTH),
        dasharray = const(GEOFENCE_DASH),
    )
    LineLayer(
        id = "route-legs",
        source = rememberGeoJsonSource(GeoJsonData.Features(MultiLineString(lineOf(legs)))),
        color = const(legColor),
        width = const(LEG_WIDTH),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
    )
}

/** A waypoint as the prototype draws it: its number in a ringed circle, filled while it is the one selected. */
@Composable
private fun WaypointMarker(
    number: Int,
    altitudeMetres: Double,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.map_waypoint, number, altitudeMetres.roundToInt())
    val primary = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(GcsTheme.sizes.minTouchTarget)
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(WAYPOINT_SIZE),
            shape = CircleShape,
            color = if (selected) primary else MaterialTheme.colorScheme.surface,
            border = BorderStroke(width = WAYPOINT_BORDER, color = primary),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = number.toString(),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else primary,
                )
            }
        }
    }
}

/** A line through [positions], or none: GeoJSON refuses a line of fewer than two, as home alone would be. */
internal fun lineOf(positions: List<Position>): List<List<Position>> =
    if (positions.size >= 2) listOf(positions) else emptyList()

private fun RouteItem.Waypoint.toPosition() = Position(longitude = longitude, latitude = latitude)

/** About 1.2 km across a phone's map: the whole 500 m geofence in sight. */
private const val ROUTE_ZOOM = 15.0

private val WAYPOINT_SIZE = 32.dp
private val WAYPOINT_BORDER = 2.dp
private val LEG_WIDTH = 3.dp
private val GEOFENCE_WIDTH = 2.dp

/** The prototype's dashed geofence: dashes and gaps in line widths. */
private val GEOFENCE_DASH = listOf(4, 3)
