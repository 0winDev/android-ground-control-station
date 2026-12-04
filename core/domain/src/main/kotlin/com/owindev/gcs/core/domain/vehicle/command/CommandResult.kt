package com.owindev.gcs.core.domain.vehicle.command

import com.owindev.gcs.core.domain.preflight.PreflightItem

/** How a command ended: exactly one per command (REQ-042). */
sealed interface CommandResult {

    data object Accepted : CommandResult

    /** The vehicle cannot execute it now and says waiting should fix it (`MAV_RESULT_TEMPORARILY_REJECTED`). */
    data object Busy : CommandResult

    /** The vehicle refused it, with its own explanation as [reason] when it sent one. */
    data class Rejected(val rejection: Rejection, val reason: String?) : CommandResult

    /**
     * No answer after [attempts] sends. The command may have taken effect whatever the flags say, so the operator
     * checks the vehicle's state: [startedByVehicle] only means the vehicle said it started, and [retriesStopped] why
     * no more attempts were made, `null` when all of them were.
     */
    data class NoAnswer(val attempts: Int, val startedByVehicle: Boolean, val retriesStopped: NotSentReason?) :
        CommandResult

    /**
     * A take off stopped before its NAV_TAKEOFF because the vehicle did not reach GUIDED: [modeChange] is the mode
     * change's own result, `null` when it was accepted but no HEARTBEAT showed GUIDED in time.
     */
    data class ModeNotChanged(val modeChange: CommandResult?) : CommandResult

    /**
     * A take off stopped for [reason] after its mode change to GUIDED was accepted and before its NAV_TAKEOFF left: the
     * vehicle may be in GUIDED, armed on the ground.
     */
    data class TakeOffStopped(val reason: NotSentReason) : CommandResult

    /** Stopped for a newer RTL or land the operator sent. */
    data object Superseded : CommandResult

    /** Never left this GCS. */
    data class NotSent(val reason: NotSentReason) : CommandResult
}

/** Why the vehicle refused a command, from `MAV_RESULT` (`common.xml`). */
enum class Rejection {
    DENIED,
    UNSUPPORTED,
    FAILED,
    CANCELLED,
    COMMAND_LONG_ONLY,
    COMMAND_INT_ONLY,
    UNSUPPORTED_FRAME,
    NOT_IN_CONTROL,
    UNKNOWN,
}

/** Why a command never left (REQ-043, REQ-048, REQ-050). */
sealed interface NotSentReason {
    /** A recording plays: nothing reaches a vehicle. */
    data object Replay : NotSentReason

    /** The system ID is not the active vehicle's, or there is none. */
    data object NotActiveVehicle : NotSentReason

    /** The active vehicle is not heard now. */
    data object LinkLost : NotSentReason

    /** The vehicle's HEARTBEATs come from another address than its first one. */
    data object RouteChanged : NotSentReason

    /** The vehicle, its link or the session changed since the command was confirmed (REQ-050). */
    data object KeyChanged : NotSentReason

    /** A take off for a vehicle whose HEARTBEAT does not show it armed. */
    data object NotArmed : NotSentReason

    /** A take off for a vehicle not known to be on the ground, by its landed state and its position both. */
    data object NotLanded : NotSentReason

    /** An upload to a vehicle whose fresh HEARTBEAT shows it armed (REQ-057). */
    data object Armed : NotSentReason

    /** An upload to a vehicle with no fresh live HEARTBEAT: whether it is armed is not known (REQ-057). */
    data object VehicleStateStale : NotSentReason

    /** An upload whose flight route is no longer valid against the vehicle's home now (REQ-055, REQ-057). */
    data object RouteNotValid : NotSentReason

    /** An upload whose vehicle's home is no longer the one its route was judged on (REQ-057). */
    data object HomeMoved : NotSentReason

    /** An upload the operator stopped (REQ-057). */
    data object StoppedByOperator : NotSentReason

    /** An arm or a take off while a route upload runs, its clear included (REQ-057). */
    data object UploadRunning : NotSentReason

    /** A take off altitude outside [TakeOffAltitudeRule]'s range. */
    data object AltitudeOutOfRange : NotSentReason

    /**
     * Another command is pending, or this one ended without answer moments ago and its late answer is still listened
     * for (ADR 0008); `pending` shows the first case only.
     */
    data object Busy : NotSentReason

    data object SendFailed : NotSentReason

    /** An arm or a take off while these pre-flight items are red. */
    data class PreflightRed(val items: List<PreflightItem>) : NotSentReason

    /** An arm while these amber pre-flight items have no acknowledgement that still counts. */
    data class PreflightUnacknowledged(val items: List<PreflightItem>) : NotSentReason
}
