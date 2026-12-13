package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
internal class TypedItemTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = routeWith(WAYPOINT)
    }

    @Test
    fun `GIVEN every field typed WHEN applied THEN the waypoint takes them all`() {
        val typed = TypedItem(
            altitude = "45,55",
            hold = "7",
            latitude = "35.3632621",
            south = true,
            longitude = "149,1652374",
            west = false,
        )
        val expected = RouteItem.Waypoint(-35.3632621, 149.1652374, altitudeMetres = 45.55, holdSeconds = 7.0)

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
        val typed = TypedItem(altitude = "200", hold = "", latitude = "91", longitude = "181")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(ItemField.entries.toSet())
    }

    @Test
    fun `GIVEN only the latitude typed WHEN applied THEN its hemisphere and the longitude stay exactly as they were`() {
        val south = WAYPOINT.copy(latitude = -40.5, longitude = -3.123456789)
        val typed = TypedItem(latitude = "41")

        val result = routeWith(south).withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Applied(routeWith(south.copy(latitude = -41.0)))
    }

    @Test
    fun `GIVEN only the longitude typed WHEN applied THEN its hemisphere and the latitude stay exactly as they were`() {
        val typed = TypedItem(longitude = "4")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Applied(routeWith(WAYPOINT.copy(longitude = -4.0)))
    }

    @ParameterizedTest
    @CsvSource(
        "SOUTH, -40.123456789, -3.75",
        "NORTH, 40.123456789, -3.75",
        "EAST, 40.123456789, 3.75",
        "WEST, 40.123456789, -3.75",
    )
    fun `GIVEN only a hemisphere chosen WHEN applied THEN it gives the same degrees its sign`(
        hemisphere: Hemisphere,
        latitude: Double,
        longitude: Double,
    ) {
        val typed = TypedItem().with(hemisphere)

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo
            TypedResult.Applied(routeWith(WAYPOINT.copy(latitude = latitude, longitude = longitude)))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "-5", "90.0000001", "40.12345678", "40º"])
    fun `GIVEN a latitude signed, off the globe, too fine or no number WHEN applied THEN it alone is refused`(
        latitude: String,
    ) {
        val typed = TypedItem(latitude = latitude, longitude = "3")

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(setOf(ItemField.LATITUDE))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "-5", "180.0000001", "3.12345678", "3º"])
    fun `GIVEN a longitude signed, off the globe, too fine or no number WHEN applied THEN it alone is refused`(
        longitude: String,
    ) {
        val typed = TypedItem(latitude = "40", longitude = longitude)

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Refused(setOf(ItemField.LONGITUDE))
    }

    @Test
    fun `GIVEN zero degrees south and west WHEN applied THEN they are plain zeros`() {
        val typed = TypedItem(latitude = "0", south = true, longitude = "0", west = true)

        val result = route.withTyped(item = 1, typed)

        result shouldBeEqualTo TypedResult.Applied(routeWith(WAYPOINT.copy(latitude = 0.0, longitude = 0.0)))
    }

    @Test
    fun `GIVEN a position typed for the take off WHEN applied THEN it is refused`() {
        val typed = TypedItem(latitude = "40").with(Hemisphere.EAST)

        val result = route.withTyped(item = 0, typed)

        result shouldBeEqualTo TypedResult.Refused(ItemField.Position)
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
