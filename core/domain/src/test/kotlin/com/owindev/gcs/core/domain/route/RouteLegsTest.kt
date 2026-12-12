package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNear
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource

@Tag("REQ-061")
class RouteLegsTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = routeThrough(SITL_FIRST, SITL_SECOND)
    }

    @ParameterizedTest
    @MethodSource("references")
    fun `GIVEN two waypoints WHEN measuring the legs THEN each is GeographicLib's from the previous point`(
        reference: Reference,
    ) {
        val through = routeThrough(reference.first, reference.second)

        val result = through.legMetres(reference.home).filterNotNull()

        result.size shouldBeEqualTo 2
        result[0].shouldBeNear(reference.metres.first, TENTH_OF_A_MILLIMETRE)
        result[1].shouldBeNear(reference.metres.second, TENTH_OF_A_MILLIMETRE)
    }

    @Test
    fun `GIVEN a take off and an end WHEN measuring the legs THEN they have none`() {
        val measured = listOf(false, true, true, false)

        val result = route.legMetres(SITL).map { it != null }

        result shouldBeEqualTo measured
    }

    @Test
    fun `GIVEN no home WHEN measuring the legs THEN only the first waypoint has none`() {
        val measured = listOf(false, false, true, false)

        val result = route.legMetres(home = null).map { it != null }

        result shouldBeEqualTo measured
    }

    @ParameterizedTest
    @CsvSource("4e-8, 0.0", "0.0, 4e-8")
    fun `GIVEN a waypoint between two steps of 1e-7 degrees WHEN measuring THEN it is measured where it is sent`(
        north: Double,
        east: Double,
    ) {
        val drawn = routeThrough(SITL_FIRST.first + north to SITL_FIRST.second + east, SITL_SECOND)

        val result = drawn.legMetres(SITL)

        result shouldBeEqualTo route.legMetres(SITL)
    }

    data class Reference(
        val home: Home,
        val first: Pair<Double, Double>,
        val second: Pair<Double, Double>,
        val metres: Pair<Double, Double>,
    )

    private companion object {
        const val TENTH_OF_A_MILLIMETRE = 1e-4
        val SITL = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)
        val SITL_FIRST = -35.3614594 to 149.1690489
        val SITL_SECOND = -35.3669647 to 149.1666026

        // tools/geo/route_reference.py, "legs": GeographicLib 2.1's Geodesic.Inverse on WGS84.
        @JvmStatic
        fun references() = listOf(
            Reference(SITL, SITL_FIRST, SITL_SECOND, metres = 399.996944 to 650.001684),
            Reference(
                home = Home(latitude = 10.0, longitude = 179.9999, altitudeMsl = 0.0),
                first = 10.0018082 to -179.9969404,
                second = 9.9962860 to -179.9989681,
                metres = 400.005176 to 649.999211,
            ),
        )

        fun routeThrough(vararg positions: Pair<Double, Double>) = Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
                positions.map { (latitude, longitude) ->
                    RouteItem.Waypoint(latitude, longitude, altitudeMetres = 30.0, holdSeconds = 0.0)
                } +
                RouteItem.ReturnToLaunch,
        )
    }
}
