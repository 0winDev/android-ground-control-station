package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteViolation
import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@Tag("REQ-055")
class ViolationTextTest {

    @ParameterizedTest
    @CsvSource(
        "567.4, 500.0, 567, 500",
        "500.6, 500.0, 501, 500",
        "500.01, 500.0, '500,01', 500",
        "500.001, 500.0, '500,01', 500",
        "250.6, 250.5, 251, '250,5'",
        "250.4, 250.25, '250,4', '250,25'",
        "10000.0, 500.0, 10000, 500",
    )
    fun `GIVEN a waypoint outside WHEN shown THEN its distance never reads as the radius`(
        distance: Double,
        radius: Double,
        shown: String,
        shownRadius: String,
    ) {
        val violation = RouteViolation.OutsideGeofence(item = 2, distanceMetres = distance)

        val result = violation.words(ROUTE.copy(geofenceRadiusMetres = radius), SPANISH)

        result shouldBeEqualTo ViolationWords(R.string.mission_violation_outside, listOf(2, shown, shownRadius))
    }

    @Test
    fun `GIVEN a waypoint over 10 km away or off the globe WHEN shown THEN it gives no distance`() {
        val distances = listOf(10_000.1, null)

        val result = distances.map { RouteViolation.OutsideGeofence(item = 1, it).words(ROUTE, SPANISH) }

        result shouldBeEqualTo listOf(
            ViolationWords(R.string.mission_violation_outside_far, listOf(1)),
            ViolationWords(R.string.mission_violation_off_the_globe, listOf(1)),
        )
    }

    @Test
    fun `GIVEN every other violation WHEN shown THEN each has its own words and limits`() {
        val violations = listOf(
            RouteViolation.Empty,
            RouteViolation.TooManyItems(161),
            RouteViolation.GeofenceTooLarge,
            RouteViolation.FirstNotTakeOff(0),
            RouteViolation.LastNotReturnOrLand(2),
            RouteViolation.MisplacedTakeOff(1),
            RouteViolation.MisplacedEnd(1),
            RouteViolation.AltitudeOutOfRange(1),
            RouteViolation.HoldOutOfRange(1),
            RouteViolation.LegOutsideGeofence(from = 1, to = 2),
        )

        val result = violations.map { it.words(ROUTE, SPANISH) }

        result shouldBeEqualTo listOf(
            ViolationWords(R.string.mission_violation_empty),
            ViolationWords(R.string.mission_violation_too_many_items, listOf(161, 160)),
            ViolationWords(R.string.mission_violation_geofence_too_large, listOf(500)),
            ViolationWords(R.string.mission_violation_first_not_take_off),
            ViolationWords(R.string.mission_violation_last_not_end),
            ViolationWords(R.string.mission_violation_misplaced_take_off),
            ViolationWords(R.string.mission_violation_misplaced_end),
            ViolationWords(R.string.mission_violation_altitude, listOf(2, 120)),
            ViolationWords(R.string.mission_violation_hold, listOf(65_535)),
            null,
        )
    }

    @Test
    fun `GIVEN every violation WHEN placing it THEN it is on its item or the route, and a leg only on the map`() {
        val violations = listOf(
            RouteViolation.Empty,
            RouteViolation.TooManyItems(161),
            RouteViolation.GeofenceTooLarge,
            RouteViolation.FirstNotTakeOff(0),
            RouteViolation.LastNotReturnOrLand(1),
            RouteViolation.MisplacedTakeOff(2),
            RouteViolation.MisplacedEnd(3),
            RouteViolation.AltitudeOutOfRange(4),
            RouteViolation.HoldOutOfRange(5),
            RouteViolation.OutsideGeofence(6, distanceMetres = 567.0),
            RouteViolation.LegOutsideGeofence(from = 1, to = 2),
        )

        val result = violations.map { it.item to it.isOfTheRoute }

        result shouldBeEqualTo List(3) { null to true } + (0..6).map { it to false } + (null to false)
    }

    private companion object {
        val SPANISH: Locale = Locale.forLanguageTag("es-ES")
        val ROUTE = Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
                List(2) { RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0) } +
                RouteItem.ReturnToLaunch,
        )
    }
}
