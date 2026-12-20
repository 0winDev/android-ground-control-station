package com.owindev.gcs.core.domain.vehicle.command

import com.owindev.gcs.core.domain.preflight.PreflightItem
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.readback.MissionDifference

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

    /**
     * A route's start the vehicle accepted, with no HEARTBEAT after that answer showing it armed: ArduCopter accepts one
     * while disarmed too, enters AUTO and never takes off, and AUTO refuses the next arm.
     */
    data object AcceptedNotArmed : CommandResult

    /** A route's start accepted after it had ended without answer: only told, nothing is sent for it (ADR 0008). */
    data object AcceptedLate : CommandResult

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

    /** A take off or a route's start for a vehicle whose HEARTBEAT does not show it armed. */
    data object NotArmed : NotSentReason

    /**
     * A take off or a route's start for a vehicle not known to be on the ground, by its landed state and its position
     * both.
     */
    data object NotLanded : NotSentReason

    /** An upload to a vehicle whose fresh HEARTBEAT shows it armed (REQ-057). */
    data object Armed : NotSentReason

    /** An upload or a route's start with no fresh live HEARTBEAT: armed or not is unknown (REQ-057, REQ-060). */
    data object VehicleStateStale : NotSentReason

    /** An upload whose flight route is no longer valid against the vehicle's home now (REQ-055, REQ-057). */
    data object RouteNotValid : NotSentReason

    /** An upload whose vehicle's home is no longer the one its route was judged on (REQ-057). */
    data object HomeMoved : NotSentReason

    /** An upload the operator stopped (REQ-057). */
    data object StoppedByOperator : NotSentReason

    /** An arm or a take off while a route upload runs, its clear included (REQ-057). */
    data object UploadRunning : NotSentReason

    /** An upload, arm, take off or route start while the link's key is being made, changed or removed (REQ-067). */
    data object KeyChanging : NotSentReason

    /** A take off altitude outside [TakeOffAltitudeRule]'s range. */
    data object AltitudeOutOfRange : NotSentReason

    /**
     * Another command is pending, or this one ended without answer moments ago and its late answer is still listened
     * for (ADR 0008); `pending` shows the first case only.
     */
    data object Busy : NotSentReason

    data object SendFailed : NotSentReason

    /** The link's signing key is not read yet or cannot be read: it would leave unsigned (REQ-064). */
    data object SigningKeyUnavailable : NotSentReason

    /** An arm or a take off while these pre-flight items are red. */
    data class PreflightRed(val items: List<PreflightItem>) : NotSentReason

    /** An arm while these amber pre-flight items have no acknowledgement that still counts. */
    data class PreflightUnacknowledged(val items: List<PreflightItem>) : NotSentReason

    /** A route's start with no complete read of the vehicle's mission on its key (REQ-060). */
    data object MissionReadMissing : NotSentReason

    /** A route's start whose read of the vehicle's mission started more than 10 s before it would leave (REQ-060). */
    data object MissionReadTooOld : NotSentReason

    /** A route's start while the vehicle's mission, as read, is not the route (REQ-060). */
    data class MissionDiffers(val differences: List<MissionDifference>) : NotSentReason

    /** A route's start while the route, judged again against the vehicle's home now, is not valid (REQ-055, REQ-060). */
    data class RouteNotValidNow(val verdict: RouteVerdict) : NotSentReason

    /** A route's start while the vehicle's current item is [seq], so it would resume there, not at item 1 (REQ-060). */
    data class NotAtFirstItem(val seq: Int) : NotSentReason

    /** A route's start with no recent live MISSION_CURRENT: where the vehicle would start is unknown (REQ-060). */
    data object MissionCurrentStale : NotSentReason

    /** A route's start from where no route is held, such as the command bar: the flight screen gives it (#159). */
    data object NoRoute : NotSentReason
}
