package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.route.RouteItemEditing.withAltitude
import com.owindev.gcs.core.domain.route.RouteItemEditing.withHold
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
class RouteItemEditingTest {

    private lateinit var route: Route

    @BeforeEach
    fun setUp() {
        route = Route(items = listOf(TAKE_OFF, WAYPOINT, RouteItem.ReturnToLaunch))
    }

    @ParameterizedTest
    @ValueSource(doubles = [2.0, 45.5, 120.0])
    fun `GIVEN a waypoint WHEN typing an altitude within 2 to 120 m THEN only its altitude changes`(metres: Double) {
        val expected = edited(item = 1, WAYPOINT.copy(altitudeMetres = metres))

        val result = route.withAltitude(item = 1, metres)

        result shouldBeEqualTo expected
    }

    @Test
    fun `GIVEN the take off WHEN typing an altitude THEN it takes off to it`() {
        val expected = edited(item = 0, RouteItem.TakeOff(altitudeMetres = 15.0))

        val result = route.withAltitude(item = 0, metres = 15.0)

        result shouldBeEqualTo expected
    }

    @ParameterizedTest
    @ValueSource(doubles = [1.99, 120.01, 0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY])
    fun `GIVEN a waypoint WHEN typing an altitude outside 2 to 120 m THEN it is refused`(metres: Double) {
        val item = 1

        val result = route.withAltitude(item, metres)

        result shouldBeEqualTo RouteEdit.OutOfRange
    }

    @ParameterizedTest
    @ValueSource(doubles = [0.0, 7.0, 65_535.0])
    fun `GIVEN a waypoint WHEN typing a hold of whole seconds THEN only its hold changes`(seconds: Double) {
        val expected = edited(item = 1, WAYPOINT.copy(holdSeconds = seconds))

        val result = route.withHold(item = 1, seconds)

        result shouldBeEqualTo expected
    }

    @ParameterizedTest
    @ValueSource(doubles = [-1.0, 65_536.0, 2.5, 65_534.5, Double.NaN, Double.POSITIVE_INFINITY])
    fun `GIVEN a waypoint WHEN typing a hold out of range or with a fraction THEN it is refused`(seconds: Double) {
        val item = 1

        val result = route.withHold(item, seconds)

        result shouldBeEqualTo RouteEdit.OutOfRange
    }

    @Test
    fun `GIVEN items without the value typed WHEN typing it THEN it is refused`() {
        val edits = listOf(
            route.withAltitude(item = 2, metres = 30.0),
            route.withAltitude(item = 3, metres = 30.0),
            route.withHold(item = 0, seconds = 5.0),
        )

        val result = edits.distinct()

        result shouldBeEqualTo listOf(RouteEdit.NotAWaypoint)
    }

    private fun edited(item: Int, changed: RouteItem) = RouteEdit.Edited(
        route = route.copy(items = route.items.toMutableList().also { it[item] = changed }),
        item = item,
    )

    private companion object {
        val TAKE_OFF = RouteItem.TakeOff(altitudeMetres = 10.0)
        val WAYPOINT =
            RouteItem.Waypoint(latitude = 40.25, longitude = -3.75, altitudeMetres = 30.0, holdSeconds = 5.0)
    }
}
