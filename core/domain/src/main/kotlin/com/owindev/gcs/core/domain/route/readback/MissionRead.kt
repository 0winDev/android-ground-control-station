package com.owindev.gcs.core.domain.route.readback

import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import kotlin.time.ComparableTimeMark

/** What is known of the active vehicle's mission (REQ-058): only a complete download says what is on board. */
sealed interface MissionRead {

    data class Unknown(val reason: UnknownReason) : MissionRead

    /** [mission] was downloaded whole on [key]; a change made after [startedAt] may not be in it. */
    data class Read(val key: CommandKey, val mission: VehicleMission, val startedAt: ComparableTimeMark) : MissionRead
}

/** Why the vehicle's mission is not known. */
sealed interface UnknownReason {

    data object NotRead : UnknownReason

    data object Reading : UnknownReason

    /** An upload is changing it. */
    data object Uploading : UnknownReason

    data class Failed(val failure: ReadFailure) : UnknownReason
}

/** How a download ended without the whole mission. */
sealed interface ReadFailure {

    data object NoAnswer : ReadFailure

    data class Refused(val result: MissionResult) : ReadFailure

    /** The vehicle's item count changed during the download. */
    data object Changed : ReadFailure

    /** The sender's checks refused a request. */
    data class NotSent(val reason: NotSentReason) : ReadFailure
}

/** The mission a vehicle holds, without home, its item 0. */
sealed interface VehicleMission {

    /** Every item in order; none is an empty mission. */
    data class Items(val items: List<VehicleItem>) : VehicleMission

    /** Its [count] items are more than a route may have, so they were not downloaded. */
    data class TooLong(val count: Int) : VehicleMission
}

sealed interface VehicleItem {

    data class Known(val item: RouteItem) : VehicleItem

    /** No route of this app can hold it: another command or altitude frame, or a land with a position. */
    data object Other : VehicleItem
}
