package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

@Tag("REQ-061")
internal class RouteRowTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = routeEndingIn(RouteItem.ReturnToLaunch)
    }

    @Test
    fun `GIVEN a route around home WHEN listed THEN each item has its number, altitude and leg in order`() {
        val expected = listOf(
            RouteRow.TakeOff(altitudeMetres = 10.0),
            RouteRow.Waypoint(number = 1, altitudeMetres = 30.0, leg = LegLength.Metres(400)),
            RouteRow.Waypoint(number = 2, altitudeMetres = 45.6, leg = LegLength.Metres(650)),
            RouteRow.End(RouteEnd.RETURN_TO_LAUNCH),
        )

        val result = routeRows(route, HOME)

        result shouldBeEqualTo expected
    }

    @Test
    fun `GIVEN no home WHEN listed THEN only the first waypoint has no leg`() {
        val expected = listOf(null, LegLength.Metres(650))

        val result = routeRows(route, home = null).filterIsInstance<RouteRow.Waypoint>().map { it.leg }

        result shouldBeEqualTo expected
    }

    @Test
    fun `GIVEN a route ending in a land WHEN listed THEN its last row says so`() {
        val landing = routeEndingIn(RouteItem.Land)

        val result = routeRows(landing, HOME).last()

        result shouldBeEqualTo RouteRow.End(RouteEnd.LAND)
    }

    @ParameterizedTest
    @MethodSource("lengths")
    fun `GIVEN a leg WHEN shown THEN it is in whole metres, then in km, and has no figure past 10 km`(
        metres: Double,
        expected: LegLength,
    ) {
        val leg = metres

        val result = legLength(leg)

        result shouldBeEqualTo expected
    }

    private companion object {
        // Two legs of tools/geo/route_reference.py, 400.0 and 650.0 m.
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)

        fun routeEndingIn(end: RouteItem) = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(-35.3614594, 149.1690489, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.Waypoint(-35.3669647, 149.1666026, altitudeMetres = 45.6, holdSeconds = 0.0),
                end,
            ),
        )

        @JvmStatic
        fun lengths() = listOf(
            arrayOf(0.4, LegLength.Metres(0)),
            arrayOf(999.4, LegLength.Metres(999)),
            arrayOf(999.5, LegLength.Kilometres(0.9995)),
            arrayOf(10_000.0, LegLength.Kilometres(10.0)),
            arrayOf(10_000.1, LegLength.Far),
        )
    }
}
