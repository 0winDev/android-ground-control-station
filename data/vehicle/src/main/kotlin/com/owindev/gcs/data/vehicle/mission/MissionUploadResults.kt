package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason

internal fun UploadResult.mayHoldMoreThanPrevious(): Boolean = when (this) {
    is UploadResult.Rejected -> vehicleMayHold != OnBoardMission.Previous
    is UploadResult.Failed -> vehicleMayHold != OnBoardMission.Previous
    is UploadResult.NoAnswer -> vehicleMayHold != OnBoardMission.Previous
    UploadResult.Accepted, is UploadResult.NotSent -> false
}

/** Once cleared, the vehicle holds no mission; otherwise it may still hold what the failure says. */
internal fun UploadResult.withClear(clear: MissionClear): UploadResult {
    fun held(mayHold: OnBoardMission) = if (clear == MissionClear.Cleared) OnBoardMission.Cleared else mayHold
    return when (this) {
        is UploadResult.Rejected -> copy(vehicleMayHold = held(vehicleMayHold), clear = clear)
        is UploadResult.Failed -> copy(vehicleMayHold = held(vehicleMayHold), clear = clear)
        is UploadResult.NoAnswer -> copy(vehicleMayHold = held(vehicleMayHold), clear = clear)
        UploadResult.Accepted, is UploadResult.NotSent -> this
    }
}

// A failure is built with nothing cleared; `end` clears the vehicle's mission when it may need it.
internal fun rejected(result: MissionResult, held: OnBoardMission) =
    UploadResult.Rejected(result, held, MissionClear.NotNeeded)

internal fun failed(request: BadRequest, held: OnBoardMission) =
    UploadResult.Failed(request, held, MissionClear.NotNeeded)

internal fun noAnswer(stoppedBy: NotSentReason?, held: OnBoardMission) =
    UploadResult.NoAnswer(stoppedBy, held, MissionClear.NotNeeded)

private val MISSION_RESULTS = mapOf(
    1 to MissionResult.ERROR,
    2 to MissionResult.UNSUPPORTED_FRAME,
    3 to MissionResult.UNSUPPORTED,
    4 to MissionResult.NO_SPACE,
    5 to MissionResult.INVALID,
    6 to MissionResult.INVALID_PARAM1,
    7 to MissionResult.INVALID_PARAM2,
    8 to MissionResult.INVALID_PARAM3,
    9 to MissionResult.INVALID_PARAM4,
    10 to MissionResult.INVALID_PARAM5_X,
    11 to MissionResult.INVALID_PARAM6_Y,
    12 to MissionResult.INVALID_PARAM7,
    14 to MissionResult.DENIED,
    15 to MissionResult.OPERATION_CANCELLED,
)

/** `MAV_MISSION_RESULT` (`common.xml`, mavlink/mavlink master). */
internal fun missionResultOf(type: Int): MissionResult = MISSION_RESULTS[type] ?: MissionResult.UNKNOWN
