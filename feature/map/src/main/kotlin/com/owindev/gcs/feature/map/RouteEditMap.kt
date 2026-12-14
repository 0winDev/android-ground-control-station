package com.owindev.gcs.feature.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.UiComposable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.geo.GeoCircle
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.telemetry.Home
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
 * through each waypoint, and the waypoints, numbered in order. A tap on the map is [onTap] at that position, a
 * tap on a waypoint is [onSelect] with its index in the route's items, and a drag moves it under the finger through
 * [onMove]; a cancelled drag puts it back where it was. The camera centres on the first
 * waypoint, or on home without one, once for each [session]: a saved route just opened may be far away. A drag never
 * goes on into another session's route. A leg or a waypoint in [violations] is marked by its colour and its shape.
 */
// Without @UiComposable the compiler infers MapLibre's own applier from the map content, and callers cannot use it.
@Composable
@UiComposable
fun RouteEditMap(
    route: Route,
    home: Home?,
    selected: Int?,
    session: Int,
    violations: List<RouteViolation>,
    onTap: (latitude: Double, longitude: Double) -> Unit,
    onSelect: (item: Int) -> Unit,
    onMove: (item: Int, latitude: Double, longitude: Double) -> Unit,
    modifier: Modifier = Modifier,
) {
    val start = rememberMapStyleStart()
    val legColor = MaterialTheme.colorScheme.primary
    val geofenceColor = GcsTheme.colors.caution
    val outsideColor = MaterialTheme.colorScheme.error
    val legs = remember(route, home, violations) {
        routeLegs(route, home?.let { MapPoint(it.latitude, it.longitude) }, violations)
    }
    val notValid = remember(violations) { violations.waypointsNotValid() }
    val mapState = rememberMapState(
        baseStyle = start.style,
        initialCameraPosition = CameraPosition(zoom = WORLD_ZOOM),
    ) {
        GeofenceLayer(route = route, home = home, color = geofenceColor)
        LegLayers(legs = legs, color = legColor, outsideColor = outsideColor)
    }
    start.Follow(mapState)
    val centre = route.items.firstNotNullOfOrNull { (it as? RouteItem.Waypoint)?.toPosition() }
        ?: home?.let { Position(longitude = it.longitude, latitude = it.latitude) }
    var centred by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(mapState, centre != null, session) {
        if (centred == session || centre == null) return@LaunchedEffect
        mapState.awaitViewport()
        mapState.animateCamera(CameraUpdate(center = centre, zoom = ROUTE_ZOOM))
        centred = session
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
    val density = LocalDensity.current
    var mapInRoot by remember { mutableStateOf(Offset.Zero) }
    var dragged by remember(session) { mutableStateOf<Pair<Int, Position>?>(null) }
    // A marker removed in mid drag still cancels it, after the next route is in place.
    val currentSession by rememberUpdatedState(session)
    val move = { item: Int, to: Position ->
        if (session == currentSession) onMove(item, to.latitude, to.longitude)
    }
    val drag = WaypointDrag(
        onStart = { item, from -> dragged = item to from },
        onTo = { item, fingerInRoot ->
            mapState.positionFromScreenLocation(onMap(fingerInRoot, mapInRoot, density.density))
                ?.let { move(item, it) }
        },
        onCancel = {
            dragged?.let { (item, from) -> move(item, from) }
            dragged = null
        },
        onEnd = { dragged = null },
    )
    MaplibreMap(
        modifier = modifier.onGloballyPositioned { mapInRoot = it.positionInRoot() },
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
                key(session, item) {
                    WaypointMarker(
                        number = number,
                        altitudeMetres = routeItem.altitudeMetres,
                        selected = item == selected,
                        valid = item !in notValid,
                        onClick = { onSelect(item) },
                        drag = drag.of(item, routeItem.toPosition()),
                        modifier = Modifier.placedAt(routeItem.toPosition()),
                    )
                }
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

/** The geofence circle, dashed. */
@Composable
@MaplibreComposable
private fun GeofenceLayer(route: Route, home: Home?, color: Color) {
    val circle = home?.let { GeoCircle.around(it.latitude, it.longitude, route.geofenceRadiusMetres) }.orEmpty()
    LineLayer(
        id = "route-geofence",
        source = rememberGeoJsonSource(
            GeoJsonData.Features(MultiLineString(lineOf(circle.map { Position(it.longitude, it.latitude) }))),
        ),
        color = const(color),
        width = const(GEOFENCE_WIDTH),
        dasharray = const(GEOFENCE_DASH),
    )
}

/** The legs from home through each waypoint; one that leaves the geofence is dashed too, never told by colour alone. */
@Composable
@MaplibreComposable
internal fun LegLayers(legs: RouteLegs, color: Color, outsideColor: Color) {
    LineLayer(
        id = "route-legs",
        source = rememberGeoJsonSource(GeoJsonData.Features(MultiLineString(legs.inside))),
        color = const(color),
        width = const(LEG_WIDTH),
        cap = const(LineCap.Round),
        join = const(LineJoin.Round),
    )
    LineLayer(
        id = "route-legs-outside",
        source = rememberGeoJsonSource(GeoJsonData.Features(MultiLineString(legs.outside))),
        color = const(outsideColor),
        width = const(LEG_WIDTH),
        dasharray = const(OUTSIDE_DASH),
    )
}

/**
 * A waypoint as the prototype draws it: its number in a ringed circle, filled while it is the one selected, and with a
 * "!" while it is not [valid].
 */
@Composable
private fun WaypointMarker(
    number: Int,
    altitudeMetres: Double,
    selected: Boolean,
    valid: Boolean,
    onClick: () -> Unit,
    drag: MarkerDrag,
    modifier: Modifier = Modifier,
) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val currentDrag by rememberUpdatedState(drag)
    val locale = LocalConfiguration.current.locales[0]
    val altitude = decimalText(altitudeMetres, RouteLimits.ALTITUDE_DECIMALS, locale)
    val measures = stringResource(R.string.map_waypoint, number, altitude)
    val description = if (valid) measures else stringResource(R.string.map_waypoint_not_valid, measures)
    val colors = MaterialTheme.colorScheme
    val ring = if (valid) colors.primary else colors.error
    val onRing = if (valid) colors.onPrimary else colors.onError
    Box(
        modifier = modifier
            .size(GcsTheme.sizes.minTouchTarget)
            .onGloballyPositioned { coordinates = it }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { currentDrag.onStart() },
                    onDragEnd = { currentDrag.onEnd() },
                    onDragCancel = { currentDrag.onCancel() },
                ) { change, _ ->
                    coordinates?.let { currentDrag.onTo(it.localToRoot(change.position)) }
                }
            }
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.size(WAYPOINT_SIZE),
            shape = CircleShape,
            color = if (selected) ring else colors.surface,
            border = BorderStroke(width = WAYPOINT_BORDER, color = ring),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = if (valid) "$number" else "$number!",
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) onRing else ring,
                )
            }
        }
    }
}

/** One waypoint's drag: where it started, the finger in the root's pixels, its end or cancellation. */
internal class MarkerDrag(
    val onStart: () -> Unit,
    val onTo: (fingerInRoot: Offset) -> Unit,
    val onEnd: () -> Unit,
    val onCancel: () -> Unit,
)

/** The map's drag callbacks, handed to each waypoint with its index and position. */
private class WaypointDrag(
    val onStart: (item: Int, from: Position) -> Unit,
    val onTo: (item: Int, fingerInRoot: Offset) -> Unit,
    val onCancel: () -> Unit,
    val onEnd: () -> Unit,
) {
    fun of(item: Int, from: Position) = MarkerDrag(
        onStart = { onStart(item, from) },
        onTo = { onTo(item, it) },
        onEnd = onEnd,
        onCancel = onCancel,
    )
}

/**
 * The finger on the map, in dp from its top left corner. It is read in the root's pixels, never the marker's: the
 * marker follows the finger, so in its own coordinates the finger would barely move.
 */
internal fun onMap(fingerInRoot: Offset, mapInRoot: Offset, density: Float): DpOffset =
    DpOffset(x = ((fingerInRoot.x - mapInRoot.x) / density).dp, y = ((fingerInRoot.y - mapInRoot.y) / density).dp)

/** A line through [positions], or none: GeoJSON refuses a line of fewer than two, as home alone would be. */
internal fun lineOf(positions: List<Position>): List<List<Position>> =
    if (positions.size >= 2) listOf(positions) else emptyList()

/** The route's legs as lines of two points, apart by whether they leave the geofence. */
internal class RouteLegs(val inside: List<List<Position>>, val outside: List<List<Position>>) {
    companion object {
        val NONE = RouteLegs(inside = emptyList(), outside = emptyList())
    }
}

/** From home, if it is known, through each waypoint. A leg is known by the item it goes to, as in its violation. */
internal fun routeLegs(route: Route, home: MapPoint?, violations: List<RouteViolation>): RouteLegs {
    val leaving = violations.filterIsInstance<RouteViolation.LegOutsideGeofence>().mapTo(mutableSetOf()) { it.to }
    val waypoints = route.items.withIndex()
        .mapNotNull { (item, value) -> (value as? RouteItem.Waypoint)?.let { item to it.toPosition() } }
    val start = listOfNotNull(home?.let { HOME_POINT to it.toPosition() })
    val (outside, inside) = (start + waypoints).zipWithNext().partition { (_, to) -> to.first in leaving }
    return RouteLegs(inside = inside.map { it.asLine() }, outside = outside.map { it.asLine() })
}

private fun Pair<Pair<Int, Position>, Pair<Int, Position>>.asLine() = listOf(first.second, second.second)

/** The waypoints with a violation of their own; a leg's is drawn on the leg. */
internal fun List<RouteViolation>.waypointsNotValid(): Set<Int> = mapNotNullTo(mutableSetOf()) {
    when (it) {
        is RouteViolation.OutsideGeofence -> it.item
        is RouteViolation.AltitudeOutOfRange -> it.item
        is RouteViolation.HoldOutOfRange -> it.item
        else -> null
    }
}

internal fun RouteItem.Waypoint.toPosition() = Position(longitude = longitude, latitude = latitude)

/** About 1.2 km across a phone's map: the whole 500 m geofence in sight. */
private const val ROUTE_ZOOM = 15.0

internal val WAYPOINT_SIZE = 32.dp
internal val WAYPOINT_BORDER = 2.dp
private val LEG_WIDTH = 3.dp
private val GEOFENCE_WIDTH = 2.dp

/** The prototype's dashed geofence: dashes and gaps in line widths. */
private val GEOFENCE_DASH = listOf(4, 3)

/** Shorter than the geofence's, so the two are told apart where they cross. */
private val OUTSIDE_DASH = listOf(2, 1)

/** Home is no item of the route. */
private const val HOME_POINT = -1
