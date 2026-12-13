package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.route.RouteEditing.end
import com.owindev.gcs.core.domain.route.RouteEditing.withEnd
import com.owindev.gcs.core.domain.route.RouteEditing.withGeofenceRadius
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointAdded
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointDeleted
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointMoved
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
class RouteEditingTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = RouteEditing.newRoute()
    }

    @Test
    fun `GIVEN nothing WHEN starting a route THEN it takes off to 10 m and returns to launch inside 500 m`() {
        val result = route

        result shouldBeEqualTo Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0), RouteItem.ReturnToLaunch),
            geofenceRadiusMetres = 500.0,
        )
    }

    @Test
    fun `GIVEN a new route WHEN adding a waypoint THEN it goes before the end at 30 m with no hold`() {
        val result = route.withWaypointAdded(LATITUDE, LONGITUDE)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch)),
            item = 1,
        )
    }

    @Test
    fun `GIVEN a waypoint at 45 m WHEN adding another THEN it takes 45 m`() {
        route = route.copy(items = listOf(takeOff, waypoint(altitude = 45.0), RouteItem.Land))

        val result = route.withWaypointAdded(OTHER_LATITUDE, OTHER_LONGITUDE)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(
                items = listOf(
                    takeOff,
                    waypoint(altitude = 45.0),
                    waypoint(OTHER_LATITUDE, OTHER_LONGITUDE, altitude = 45.0),
                    RouteItem.Land,
                ),
            ),
            item = 2,
        )
    }

    @Test
    fun `GIVEN a route without an end WHEN adding a waypoint THEN it goes last`() {
        route = route.copy(items = listOf(takeOff))

        val result = route.withWaypointAdded(LATITUDE, LONGITUDE)

        result shouldBeEqualTo RouteEdit.Edited(route = route.copy(items = listOf(takeOff, waypoint())), item = 1)
    }

    @Test
    fun `GIVEN a route one item below the limit WHEN adding a waypoint THEN it is added`() {
        route = routeOf(size = 159)

        val result = (route.withWaypointAdded(LATITUDE, LONGITUDE) as RouteEdit.Edited).route.items.size

        result shouldBeEqualTo 160
    }

    @Test
    fun `GIVEN a route of 160 items WHEN adding a waypoint THEN it is refused as full`() {
        route = routeOf(size = 160)

        val result = route.withWaypointAdded(LATITUDE, LONGITUDE)

        result shouldBeEqualTo RouteEdit.Full
    }

    @Test
    fun `GIVEN a longitude in the next copy of the world WHEN adding a waypoint THEN it is brought within 180°`() {
        val result = route.withWaypointAdded(LATITUDE, LONGITUDE + 360.0)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch)),
            item = 1,
        )
    }

    @ParameterizedTest
    @ValueSource(doubles = [90.000001, -90.000001, Double.NaN, Double.POSITIVE_INFINITY])
    fun `GIVEN a latitude outside the world WHEN adding a waypoint THEN it is refused`(latitude: Double) {
        val result = route.withWaypointAdded(latitude, LONGITUDE)

        result shouldBeEqualTo RouteEdit.InvalidPosition
    }

    @Test
    fun `GIVEN an infinite longitude WHEN adding a waypoint THEN it is refused`() {
        val result = route.withWaypointAdded(LATITUDE, Double.NEGATIVE_INFINITY)

        result shouldBeEqualTo RouteEdit.InvalidPosition
    }

    @Test
    fun `GIVEN a waypoint with a hold WHEN moving it THEN only its position changes`() {
        route = route.copy(items = listOf(takeOff, waypoint(altitude = 45.0, hold = 5.0), RouteItem.Land))

        val result = route.withWaypointMoved(item = 1, OTHER_LATITUDE, OTHER_LONGITUDE)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(
                items = listOf(
                    takeOff,
                    waypoint(OTHER_LATITUDE, OTHER_LONGITUDE, altitude = 45.0, hold = 5.0),
                    RouteItem.Land,
                ),
            ),
            item = 1,
        )
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 2, 3])
    fun `GIVEN an index that names no waypoint WHEN moving it THEN it is refused`(item: Int) {
        route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch))

        val result = route.withWaypointMoved(item, OTHER_LATITUDE, OTHER_LONGITUDE)

        result shouldBeEqualTo RouteEdit.NotAWaypoint
    }

    @Test
    fun `GIVEN a waypoint WHEN moving it outside the world THEN it is refused`() {
        route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch))

        val result = route.withWaypointMoved(item = 1, Double.NaN, OTHER_LONGITUDE)

        result shouldBeEqualTo RouteEdit.InvalidPosition
    }

    @Test
    fun `GIVEN two waypoints WHEN deleting the first THEN the second follows the take off`() {
        val second = waypoint(OTHER_LATITUDE, OTHER_LONGITUDE)
        route = route.copy(items = listOf(takeOff, waypoint(), second, RouteItem.ReturnToLaunch))

        val result = route.withWaypointDeleted(item = 1)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(items = listOf(takeOff, second, RouteItem.ReturnToLaunch)),
            item = 1,
        )
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 0, 2, 3])
    fun `GIVEN an index that names no waypoint WHEN deleting it THEN it is refused`(item: Int) {
        route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch))

        val result = route.withWaypointDeleted(item)

        result shouldBeEqualTo RouteEdit.NotAWaypoint
    }

    @Test
    fun `GIVEN a route returning to launch WHEN choosing to land THEN its end is replaced`() {
        route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch))

        val result = route.withEnd(RouteEnd.LAND)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.Land)),
            item = 2,
        )
    }

    @Test
    fun `GIVEN a route without an end WHEN choosing to return to launch THEN it is added last`() {
        route = route.copy(items = listOf(takeOff, waypoint()))

        val result = route.withEnd(RouteEnd.RETURN_TO_LAUNCH)

        result shouldBeEqualTo RouteEdit.Edited(
            route = route.copy(items = listOf(takeOff, waypoint(), RouteItem.ReturnToLaunch)),
            item = 2,
        )
    }

    @Test
    fun `GIVEN a full route without an end WHEN choosing an end THEN it is refused as full`() {
        route = route.copy(items = List(160) { takeOff })

        val result = route.withEnd(RouteEnd.LAND)

        result shouldBeEqualTo RouteEdit.Full
    }

    @Test
    fun `GIVEN a route that lands WHEN reading its end THEN it is land`() {
        route = route.copy(items = listOf(takeOff, RouteItem.Land))

        val result = route.end

        result shouldBeEqualTo RouteEnd.LAND
    }

    @Test
    fun `GIVEN a route without an end WHEN reading its end THEN there is none`() {
        route = route.copy(items = listOf(takeOff, waypoint()))

        val result = route.end

        result shouldBeEqualTo null
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.01, 120.5, 500.0])
    fun `GIVEN a route WHEN its geofence radius is within 500 m THEN only the radius changes`(metres: Double) {
        val expected = Route(items = route.items, geofenceRadiusMetres = metres)

        val result = route.withGeofenceRadius(metres)

        result shouldBeEqualTo expected
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.0, -1.0, 500.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY])
    fun `GIVEN a route WHEN its geofence radius is not within 500 m THEN it is refused`(metres: Double) {
        val result = route.withGeofenceRadius(metres)

        result shouldBeEqualTo null
    }

    private companion object {
        const val LATITUDE = 40.25
        const val LONGITUDE = -3.75
        const val OTHER_LATITUDE = 40.5
        const val OTHER_LONGITUDE = -3.5

        val takeOff = RouteItem.TakeOff(altitudeMetres = 10.0)

        fun waypoint(
            latitude: Double = LATITUDE,
            longitude: Double = LONGITUDE,
            altitude: Double = 30.0,
            hold: Double = 0.0,
        ) = RouteItem.Waypoint(latitude, longitude, altitude, hold)

        fun routeOf(size: Int) = Route(
            items =
                listOf(takeOff) + List(size - 2) { waypoint() } + RouteItem.ReturnToLaunch,
        )
    }
}
