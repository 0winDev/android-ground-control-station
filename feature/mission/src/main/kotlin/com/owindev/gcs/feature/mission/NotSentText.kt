package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import java.util.Locale

/** Why [route] did not leave, or could not now, to read after "Not uploaded:" (REQ-057). */
internal fun UploadNotSentReason.words(route: Route, locale: Locale): Words = when (this) {
    UploadNotSentReason.InvalidPlan -> Words(R.string.mission_not_sent_invalid_plan)
    is UploadNotSentReason.Refused -> Words(reason.text())
    is UploadNotSentReason.NotValid -> verdict.words(route, locale)
}

/** Its first violation and how many more, a leg left out: the waypoint at its end says why. */
private fun RouteVerdict.words(route: Route, locale: Locale): Words = when (this) {
    is RouteVerdict.Valid -> Words(R.string.mission_not_sent_route_not_valid)

    is RouteVerdict.NotJudged -> Words(reason.text())

    is RouteVerdict.Invalid -> {
        val all = violations.mapNotNull { it.words(route, locale) }
        when (all.size) {
            0 -> Words(R.string.mission_not_sent_route_invalid)
            1 -> Words(R.string.mission_not_sent_route_violation, all)
            else -> Words(R.string.mission_not_sent_route_violations, listOf(all.first(), all.size - 1))
        }
    }
}

@StringRes
private fun NotJudgedReason.text(): Int = when (this) {
    NotJudgedReason.NO_HOME -> R.string.mission_not_sent_no_home
    NotJudgedReason.STALE_HOME -> R.string.mission_not_sent_stale_home
    NotJudgedReason.NOT_LIVE -> R.string.mission_not_sent_replay
}

// One string per reason; splitting the table would only hide which reasons it covers.
@Suppress("CyclomaticComplexMethod")
@StringRes
internal fun NotSentReason.text(): Int = when (this) {
    NotSentReason.Replay -> R.string.mission_not_sent_replay

    NotSentReason.NotActiveVehicle -> R.string.mission_not_sent_not_active

    NotSentReason.LinkLost -> R.string.mission_not_sent_link_lost

    NotSentReason.RouteChanged -> R.string.mission_not_sent_address_changed

    NotSentReason.KeyChanged -> R.string.mission_not_sent_key_changed

    NotSentReason.NotLanded -> R.string.mission_not_sent_not_landed

    NotSentReason.Armed -> R.string.mission_not_sent_armed

    NotSentReason.VehicleStateStale -> R.string.mission_not_sent_vehicle_state_stale

    NotSentReason.RouteNotValid -> R.string.mission_not_sent_route_not_valid

    NotSentReason.HomeMoved -> R.string.mission_not_sent_home_moved

    NotSentReason.StoppedByOperator -> R.string.mission_not_sent_stopped_by_operator

    NotSentReason.Busy -> R.string.mission_not_sent_busy

    NotSentReason.KeyChanging -> R.string.mission_not_sent_key_changing

    NotSentReason.SendFailed -> R.string.mission_not_sent_send_failed

    NotSentReason.SigningKeyUnavailable -> R.string.mission_not_sent_signing_key

    // Only an arm, a take off or a route's start gives these.
    NotSentReason.NotArmed,
    NotSentReason.UploadRunning,
    NotSentReason.AltitudeOutOfRange,
    is NotSentReason.PreflightRed,
    is NotSentReason.PreflightUnacknowledged,
    NotSentReason.MissionReadMissing,
    NotSentReason.MissionReadTooOld,
    is NotSentReason.MissionDiffers,
    is NotSentReason.RouteNotValidNow,
    is NotSentReason.NotAtFirstItem,
    NotSentReason.MissionCurrentStale,
    NotSentReason.NoRoute,
    -> R.string.mission_not_sent_other
}
