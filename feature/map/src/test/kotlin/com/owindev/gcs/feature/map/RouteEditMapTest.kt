package com.owindev.gcs.feature.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.Position

@Tag("REQ-061")
class RouteEditMapTest {

    @Test
    fun `GIVEN home and no waypoint WHEN drawing the legs THEN there is no line`() {
        val legs = listOf(HOME)

        val result = MultiLineString(lineOf(legs)).coordinates

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN no home WHEN drawing the geofence THEN there is no line`() {
        val circle = emptyList<Position>()

        val result = MultiLineString(lineOf(circle)).coordinates

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN home and a waypoint WHEN drawing the legs THEN one line joins them`() {
        val legs = listOf(HOME, WAYPOINT)

        val result = MultiLineString(lineOf(legs)).coordinates

        result shouldBeEqualTo listOf(listOf(HOME, WAYPOINT))
    }

    @Test
    fun `GIVEN a finger in the root's pixels WHEN placing it on the map THEN it is in dp from the map's corner`() {
        val finger = Offset(x = 450f, y = 900f)

        val result = onMap(fingerInRoot = finger, mapInRoot = Offset(x = 150f, y = 300f), density = 3f)

        result shouldBeEqualTo DpOffset(x = 100.dp, y = 200.dp)
    }

    @Test
    fun `GIVEN home unknown WHEN drawing the legs THEN only the one between the waypoints is`() {
        val violations = emptyList<RouteViolation>()

        val result = routeLegs(ROUTE, home = null, violations)

        result.inside shouldBeEqualTo listOf(listOf(WAYPOINT, FAR))
        result.outside shouldBeEqualTo emptyList()
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN the leg into the second waypoint leaves the geofence WHEN drawing the legs THEN it alone is apart`() {
        val violations = listOf(RouteViolation.LegOutsideGeofence(from = 1, to = 2))

        val result = routeLegs(ROUTE, VEHICLE_HOME, violations)

        result.inside shouldBeEqualTo listOf(listOf(HOME, WAYPOINT))
        result.outside shouldBeEqualTo listOf(listOf(WAYPOINT, FAR))
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN every violation WHEN marking waypoints THEN only those of a waypoint's own values mark it`() {
        val violations = listOf(
            RouteViolation.Empty,
            RouteViolation.TooManyItems(161),
            RouteViolation.AltitudeOutOfRange(1),
            RouteViolation.HoldOutOfRange(2),
            RouteViolation.OutsideGeofence(3, distanceMetres = 567.0),
            RouteViolation.LegOutsideGeofence(from = 3, to = 4),
        )

        val result = violations.waypointsNotValid()

        result shouldBeEqualTo setOf(1, 2, 3)
    }

    private companion object {
        val HOME = Position(longitude = 149.1652374, latitude = -35.3632621)
        val WAYPOINT = Position(longitude = 149.1660000, latitude = -35.3620000)
        val FAR = Position(longitude = 149.1720000, latitude = -35.3620000)
        val VEHICLE_HOME = Home(latitude = HOME.latitude, longitude = HOME.longitude, altitudeMsl = 584.0)
        val ROUTE = Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
                listOf(WAYPOINT, FAR).map {
                    RouteItem.Waypoint(it.latitude, it.longitude, altitudeMetres = 30.0, holdSeconds = 0.0)
                } +
                RouteItem.ReturnToLaunch,
        )
    }
}
