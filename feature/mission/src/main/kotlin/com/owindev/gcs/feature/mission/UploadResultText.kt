package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import java.util.Locale

/**
 * How the upload of [route] ended, one sentence each: what happened, what the vehicle may hold, what clearing it did
 * and, unless what it holds is known, not to fly it (REQ-057, ADR 0010). What it does hold, only a read says.
 */
internal fun UploadResult.words(route: Route, locale: Locale): List<Words> = when (this) {
    UploadResult.Accepted -> listOf(Words(R.string.mission_upload_accepted))

    is UploadResult.NotSent -> listOf(
        Words(R.string.mission_upload_not_sent, listOf(reason.words(route, locale))),
        OnBoardMission.Previous.words(),
    )

    is UploadResult.Rejected -> listOf(refusedWords(result)) + leftBy(vehicleMayHold, clear)

    is UploadResult.Failed -> listOf(request.words()) + leftBy(vehicleMayHold, clear)

    is UploadResult.NoAnswer -> listOf(stoppedBy.words()) + leftBy(vehicleMayHold, clear)
}

/** ArduPilot cancels once it has waited 8 s for an item: a fault of the link, not of the route (ADR 0010). */
private fun refusedWords(result: MissionResult): Words = if (result == MissionResult.OPERATION_CANCELLED) {
    Words(R.string.mission_upload_cancelled)
} else {
    Words(R.string.mission_upload_rejected, listOf(result.words()))
}

private fun leftBy(held: OnBoardMission, clear: MissionClear): List<Words> {
    val known = held == OnBoardMission.Previous || held == OnBoardMission.Cleared
    return listOfNotNull(
        held.words(),
        clear.words().takeUnless { known },
        Words(R.string.mission_upload_do_not_fly).takeUnless { known },
    )
}

private fun NotSentReason?.words(): Words = when (this) {
    null -> Words(R.string.mission_upload_no_answer)
    NotSentReason.StoppedByOperator -> Words(R.string.mission_upload_stopped_by_operator)
    else -> Words(R.string.mission_upload_stopped, listOf(Words(text())))
}

private fun BadRequest.words(): Words = when (this) {
    is BadRequest.OutOfRange -> Words(R.string.mission_upload_failed_item, listOf(seq))
    is BadRequest.OtherMissionType -> Words(R.string.mission_upload_failed_type, listOf(missionType))
}

/** Items without home, as the route has them: the vehicle's counts include it. */
private fun OnBoardMission.words(): Words = when (this) {
    // Nothing this upload did: an earlier one, or another station, may have left a partial mission.
    OnBoardMission.Previous -> Words(R.string.mission_held_previous)

    is OnBoardMission.PreviousCut -> Words(R.string.mission_held_previous_cut, listOf(count - HOME))

    is OnBoardMission.Partial -> {
        val most = routeItems.last - HOME
        val whole = count - HOME
        when {
            // Not even home may have been stored.
            most <= 0 -> Words(R.string.mission_held_previous_cut, listOf(whole))

            most == whole -> Words(R.string.mission_held_whole, listOf(whole))

            else -> Words(R.string.mission_held_partial, listOf(most, whole))
        }
    }

    OnBoardMission.Cleared -> Words(R.string.mission_held_none)
}

/** A clear refused or not answered may still have been done: an earlier one sent may have arrived. */
private fun MissionClear.words(): Words? = when (this) {
    MissionClear.NotNeeded, MissionClear.Cleared -> null

    is MissionClear.Refused -> Words(R.string.mission_clear_refused, listOf(result.words()))

    is MissionClear.NoAnswer -> stoppedBy?.let { Words(R.string.mission_clear_stopped, listOf(Words(it.text()))) }
        ?: Words(R.string.mission_clear_no_answer)

    is MissionClear.NotSent -> Words(R.string.mission_clear_not_sent, listOf(Words(reason.text())))
}

/** As `MAV_MISSION_RESULT` describes each (`common.xml`). */
// One string per result; splitting the table would only hide which results it covers.
@Suppress("CyclomaticComplexMethod")
internal fun MissionResult.words(): Words = when (this) {
    MissionResult.ERROR -> Words(R.string.mission_result_error)

    MissionResult.UNSUPPORTED_FRAME -> Words(R.string.mission_result_unsupported_frame)

    MissionResult.UNSUPPORTED -> Words(R.string.mission_result_unsupported)

    MissionResult.NO_SPACE -> Words(R.string.mission_result_no_space)

    MissionResult.INVALID -> Words(R.string.mission_result_invalid)

    MissionResult.INVALID_PARAM1,
    MissionResult.INVALID_PARAM2,
    MissionResult.INVALID_PARAM3,
    MissionResult.INVALID_PARAM4,
    -> Words(R.string.mission_result_invalid_parameter, listOf(ordinal - MissionResult.INVALID_PARAM1.ordinal + 1))

    MissionResult.INVALID_PARAM5_X -> Words(R.string.mission_result_invalid_latitude)

    MissionResult.INVALID_PARAM6_Y -> Words(R.string.mission_result_invalid_longitude)

    MissionResult.INVALID_PARAM7 -> Words(R.string.mission_result_invalid_altitude)

    MissionResult.DENIED -> Words(R.string.mission_result_denied)

    MissionResult.OPERATION_CANCELLED -> Words(R.string.mission_result_cancelled)

    MissionResult.UNKNOWN -> Words(R.string.mission_result_unknown)
}

/** The vehicle's item 0. */
private const val HOME = 1
