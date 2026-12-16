package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import java.util.Locale
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-057")
class NotSentTextTest {

    @Test
    fun `GIVEN a route not valid WHEN shown THEN it names the first violation and how many more, legs left out`() {
        val violations = listOf(
            listOf(OUTSIDE, LEG),
            listOf(LEG, OUTSIDE, RouteViolation.HoldOutOfRange(1)),
            listOf(LEG),
        )

        val result = violations.map { UploadNotSentReason.NotValid(RouteVerdict.Invalid(it)).words() }

        val outside = Words(R.string.mission_violation_outside, listOf(1, "567", "500"))
        result shouldBeEqualTo listOf(
            Words(R.string.mission_not_sent_route_violation, listOf(outside)),
            Words(R.string.mission_not_sent_route_violations, listOf(outside, 1)),
            Words(R.string.mission_not_sent_route_invalid),
        )
    }

    @Test
    fun `GIVEN a route not judged or not built WHEN shown THEN it says why`() {
        val reasons = NotJudgedReason.entries.map { UploadNotSentReason.NotValid(RouteVerdict.NotJudged(it)) } +
            UploadNotSentReason.InvalidPlan

        val result = reasons.map { it.words() }

        result shouldBeEqualTo listOf(
            Words(R.string.mission_not_sent_no_home),
            Words(R.string.mission_not_sent_stale_home),
            Words(R.string.mission_not_sent_replay),
            Words(R.string.mission_not_sent_invalid_plan),
        )
    }

    @Test
    fun `GIVEN every reason an upload can meet WHEN shown THEN each has its own words`() {
        val reasons = listOf(
            NotSentReason.Replay,
            NotSentReason.NotActiveVehicle,
            NotSentReason.LinkLost,
            NotSentReason.RouteChanged,
            NotSentReason.KeyChanged,
            NotSentReason.NotLanded,
            NotSentReason.Armed,
            NotSentReason.VehicleStateStale,
            NotSentReason.RouteNotValid,
            NotSentReason.HomeMoved,
            NotSentReason.StoppedByOperator,
            NotSentReason.Busy,
            NotSentReason.SendFailed,
            NotSentReason.SigningKeyUnavailable,
        )

        val result = reasons.map { UploadNotSentReason.Refused(it).words() }

        result shouldBeEqualTo listOf(
            R.string.mission_not_sent_replay,
            R.string.mission_not_sent_not_active,
            R.string.mission_not_sent_link_lost,
            R.string.mission_not_sent_address_changed,
            R.string.mission_not_sent_key_changed,
            R.string.mission_not_sent_not_landed,
            R.string.mission_not_sent_armed,
            R.string.mission_not_sent_vehicle_state_stale,
            R.string.mission_not_sent_route_not_valid,
            R.string.mission_not_sent_home_moved,
            R.string.mission_not_sent_stopped_by_operator,
            R.string.mission_not_sent_busy,
            R.string.mission_not_sent_send_failed,
            R.string.mission_not_sent_signing_key,
        ).map { Words(it) }
    }

    private fun UploadNotSentReason.words() = words(ROUTE, Locale.ENGLISH)

    private companion object {
        val OUTSIDE = RouteViolation.OutsideGeofence(item = 1, distanceMetres = 567.4)
        val LEG = RouteViolation.LegOutsideGeofence(from = null, to = 1)
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
