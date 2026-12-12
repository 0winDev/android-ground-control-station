package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-061")
internal class TypedItemTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = routeWith(WAYPOINT)
    }

    @Test
    fun `GIVEN every field typed WHEN applied THEN the waypoint takes them all`() {
        val typed = TypedItem(altitude = "45,55", hold = "7")
        val expected = WAYPOINT.copy(altitudeMetres = 45.55, holdSeconds = 7.0)

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Applied(routeWith(expected))
    }

    @Test
    fun `GIVEN only the altitude typed WHEN applied THEN the rest stays exactly as it was`() {
        val typed = TypedItem(altitude = "45")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Applied(routeWith(WAYPOINT.copy(altitudeMetres = 45.0)))
    }

    @Test
    fun `GIVEN a valid altitude and a refused hold WHEN applied THEN nothing is, and only the hold is refused`() {
        val typed = TypedItem(altitude = "45", hold = "2,5")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(setOf(ItemField.HOLD))
    }

    @Test
    fun `GIVEN every field refused WHEN applied THEN each is said`() {
        val typed = TypedItem(altitude = "200", hold = "")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(setOf(ItemField.ALTITUDE, ItemField.HOLD))
    }

    @Test
    fun `GIVEN an altitude finer than a centimetre and a hold of 1 000 WHEN applied THEN both are refused`() {
        val typed = TypedItem(altitude = "119.999", hold = "1.000")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(setOf(ItemField.ALTITUDE, ItemField.HOLD))
    }

    private companion object {
        val WAYPOINT = RouteItem.Waypoint(40.123456789, -3.75, altitudeMetres = 30.0, holdSeconds = 0.0)

        fun routeWith(waypoint: RouteItem.Waypoint) =
            Route(items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0), waypoint, RouteItem.ReturnToLaunch))
    }
}
