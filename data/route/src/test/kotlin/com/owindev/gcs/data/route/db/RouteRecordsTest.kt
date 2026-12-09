package com.owindev.gcs.data.route.db

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-059")
class RouteRecordsTest {

    @Test
    fun `GIVEN a route with every kind of item WHEN written as rows and read back THEN it is the same route`() {
        val rows = stored(ROUTE)

        val result = rows.toSavedRoute()

        result shouldBeEqualTo SavedRoute(RouteId(ID), NAME, ROUTE)
    }

    @Test
    fun `GIVEN items read out of order WHEN reading the route THEN they come in seq order`() {
        val rows = stored(ROUTE).let { it.copy(items = it.items.reversed()) }

        val result = rows.toSavedRoute()?.route

        result shouldBeEqualTo ROUTE
    }

    @Test
    fun `GIVEN an item of an unknown kind WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(1) { it.copy(kind = "SPLINE_WAYPOINT") }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a gap in seq WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(items = it.items.filterNot { item -> item.seq == 1 }) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN seq starting at 1 WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(items = it.items.map { item -> item.copy(seq = item.seq + 1) }) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a waypoint without its hold WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(1) { it.copy(holdSeconds = null) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a waypoint without its latitude WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(1) { it.copy(latitude = null) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a waypoint without its longitude WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(1) { it.copy(longitude = null) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a waypoint without its altitude WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(1) { it.copy(altitudeMetres = null) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a take off without its altitude WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).withItem(0) { it.copy(altitudeMetres = null) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a blank stored name WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(route = it.route.copy(name = " ")) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a stored radius of zero WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(route = it.route.copy(geofenceRadiusMetres = 0.0)) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a stored radius that is not a number WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(route = it.route.copy(geofenceRadiusMetres = Double.NaN)) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a stored radius that is infinite WHEN reading the route THEN the whole route is dropped`() {
        val rows = stored(ROUTE).let { it.copy(route = it.route.copy(geofenceRadiusMetres = Double.POSITIVE_INFINITY)) }

        val result = rows.toSavedRoute()

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a stored route without items WHEN reading it THEN it comes back empty`() {
        val rows = stored(Route(emptyList(), RADIUS))

        val result = rows.toSavedRoute()?.route

        result shouldBeEqualTo Route(emptyList(), RADIUS)
    }

    private companion object {
        const val ID = 7L
        const val RADIUS = 350.0
        val NAME = RouteName.of("Field north")!!
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 12.5),
                RouteItem.Waypoint(
                    latitude = 40.4167754,
                    longitude = -3.7037902,
                    altitudeMetres = 30.0,
                    holdSeconds = 2.5,
                ),
                RouteItem.Land,
                RouteItem.ReturnToLaunch,
            ),
            geofenceRadiusMetres = RADIUS,
        )

        fun stored(route: Route) = RouteWithItems(
            route = routeRow(NAME, route, ID),
            items = itemRows(route).map { it.copy(routeId = ID) },
        )

        fun RouteWithItems.withItem(seq: Int, change: (RouteItemEntity) -> RouteItemEntity) =
            copy(items = items.map { if (it.seq == seq) change(it) else it })
    }
}
