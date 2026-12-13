package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-055")
@Tag("REQ-060")
class RouteVerdictTextTest {

    @Test
    fun `GIVEN a start refused for an item outside the geofence WHEN shown THEN names it as the vehicle numbers it`() {
        val verdict = invalid(RouteViolation.OutsideGeofence(3, distanceMetres = 567.0))
        val result = CommandResult.NotSent(NotSentReason.RouteNotValidNow(verdict))

        val message = messageOf(VehicleCommand.START_ROUTE, result, otherPending = false)

        message shouldBeEqualTo CommandMessage(
            R.string.hud_command_not_sent,
            listOf(
                TextArg(R.string.hud_command_start_route),
                TextArg(
                    R.string.hud_not_sent_route_invalid_now,
                    listOf(TextArg(R.string.hud_route_violation_outside_geofence, listOf(4))),
                ),
            ),
            CommandMessage.Level.CAUTION,
        )
    }

    @Test
    fun `GIVEN three violations WHEN shown THEN names the first and counts the other two`() {
        val verdict = invalid(
            RouteViolation.LegOutsideGeofence(from = null, to = 0),
            RouteViolation.OutsideGeofence(0, distanceMetres = 567.0),
            RouteViolation.AltitudeOutOfRange(2),
        )

        val result = routeNotValidWords(verdict)

        result shouldBeEqualTo TextArg(
            R.string.hud_not_sent_route_invalid_now_more,
            listOf(TextArg(R.string.hud_route_violation_leg_from_home, listOf(1)), 2),
        )
    }

    @Test
    fun `GIVEN a leg between two waypoints outside the geofence WHEN shown THEN names both ends`() {
        val verdict = invalid(RouteViolation.LegOutsideGeofence(from = 2, to = 3))

        val result = routeNotValidWords(verdict)

        result shouldBeEqualTo TextArg(
            R.string.hud_not_sent_route_invalid_now,
            listOf(TextArg(R.string.hud_route_violation_leg, listOf(3, 4))),
        )
    }

    @Test
    fun `GIVEN every violation with its item WHEN shown THEN each has its own text and limits`() {
        val violations = listOf(
            RouteViolation.Empty,
            RouteViolation.TooManyItems(161),
            RouteViolation.GeofenceTooLarge,
            RouteViolation.FirstNotTakeOff(0),
            RouteViolation.LastNotReturnOrLand(5),
            RouteViolation.MisplacedTakeOff(2),
            RouteViolation.MisplacedEnd(3),
            RouteViolation.AltitudeOutOfRange(1),
            RouteViolation.HoldOutOfRange(4),
        )

        val result = violations.map { routeNotValidWords(invalid(it))?.args?.first() }

        result shouldBeEqualTo listOf(
            TextArg(R.string.hud_route_violation_empty),
            TextArg(R.string.hud_route_violation_too_many_items, listOf(161, 160)),
            TextArg(R.string.hud_route_violation_geofence_too_large, listOf(500)),
            TextArg(R.string.hud_route_violation_first_not_take_off, listOf(1)),
            TextArg(R.string.hud_route_violation_last_not_end, listOf(6)),
            TextArg(R.string.hud_route_violation_misplaced_take_off, listOf(3)),
            TextArg(R.string.hud_route_violation_misplaced_end, listOf(4)),
            TextArg(R.string.hud_route_violation_altitude, listOf(2, 2, 120)),
            TextArg(R.string.hud_route_violation_hold, listOf(5, 65_535)),
        )
    }

    @Test
    fun `GIVEN a route that could not be judged WHEN shown THEN says why`() {
        val reasons = NotJudgedReason.entries

        val result = reasons.map { routeNotValidWords(RouteVerdict.NotJudged(it)) }

        result shouldBeEqualTo listOf(
            TextArg(R.string.hud_not_sent_route_no_home),
            TextArg(R.string.hud_not_sent_route_stale_home),
            TextArg(R.string.hud_not_sent_route_not_live),
        )
    }

    @Test
    fun `GIVEN a valid verdict WHEN shown THEN has no words of its own`() {
        val clock = TestTimeSource()
        val verdict = RouteVerdict.Valid(Timed(HOME, clock.markNow()), clock.markNow())

        val result = routeNotValidWords(verdict)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a refusal with no violation listed WHEN shown THEN falls back to the route not valid now`() {
        val result = CommandResult.NotSent(NotSentReason.RouteNotValidNow(RouteVerdict.Invalid(emptyList())))

        val message = messageOf(VehicleCommand.START_ROUTE, result, otherPending = false)

        message.args.last() shouldBeEqualTo TextArg(R.string.hud_not_sent_route_not_valid_now)
    }

    @Test
    fun `GIVEN a start from where no route is held WHEN shown THEN says there is no route, never that it is invalid`() {
        val result = CommandResult.NotSent(NotSentReason.NoRoute)

        val message = messageOf(VehicleCommand.START_ROUTE, result, otherPending = false)

        message.args.last() shouldBeEqualTo TextArg(R.string.hud_not_sent_no_route)
    }

    private fun invalid(vararg violations: RouteViolation) = RouteVerdict.Invalid(violations.toList())
}

private val HOME = Home(latitude = 40.0, longitude = -3.0, altitudeMsl = 650.0)
