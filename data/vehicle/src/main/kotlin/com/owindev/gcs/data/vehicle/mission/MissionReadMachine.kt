package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestList
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How a download ended: exactly one per download. */
internal sealed interface DownloadResult {

    data class Complete(val mission: VehicleMission) : DownloadResult

    data class Failed(val failure: ReadFailure) : DownloadResult
}

/**
 * The download of ADR 0010, one state and one transition per box and arrow of its diagram. It only decides: the caller
 * sends [Step.send], waits [Step.wait] and hands back what [target]'s autopilot sent this GCS.
 */
internal class MissionReadMachine(private val target: SystemId) {

    sealed interface State {

        /** The [attempt]th MISSION_REQUEST_LIST was asked for; [refusal] is the first error since the read began. */
        data class AskingCount(val attempt: Int, val refusal: MissionResult? = null) : State

        /** The [attempt]th request for the item after [items], of [count] with home, which is never asked for. */
        data class AskingItem(val count: Int, val items: List<VehicleItem>, val attempt: Int) : State {

            val seq: Int get() = items.size + 1
        }

        data class Ended(val result: DownloadResult) : State
    }

    /**
     * What to do on entering [state]: send [send] if any, then wait [wait] for the vehicle, a new wait replacing the
     * running one; `null` keeps the running one. [State.Ended]'s message changes nothing if it never leaves.
     */
    data class Step(val state: State, val send: MavlinkMessage? = null, val wait: Duration? = null)

    fun start(): Step = askCount(target, State.AskingCount(attempt = 1))

    /** `null` for a message that matches no arrow: it never restarts a wait. */
    fun on(state: State, message: MavlinkMessage): Step? = when (state) {
        is State.AskingCount -> onWhileAskingCount(state, message)
        is State.AskingItem -> onWhileAskingItem(state, message)
        is State.Ended -> null
    }

    private fun onWhileAskingCount(state: State.AskingCount, message: MavlinkMessage): Step? = when (message) {
        is MissionCount -> if (message.missionType == MAV_MISSION_TYPE_MISSION) onCount(message.count) else null

        // It can be the late answer of an upload or a clear: a count within the attempts still wins.
        is MissionAck -> refusalOf(message)
            ?.takeIf { state.refusal == null }
            ?.let { refusal -> Step(state.copy(refusal = refusal)) }

        else -> null
    }

    private fun onWhileAskingItem(state: State.AskingItem, message: MavlinkMessage): Step? = when (message) {
        is MissionItemInt -> {
            val isAskedFor = message.missionType == MAV_MISSION_TYPE_MISSION && message.seq == state.seq
            if (isAskedFor) onItem(state, message) else null
        }

        is MissionCount -> {
            val isChange = message.missionType == MAV_MISSION_TYPE_MISSION && message.count != state.count
            if (isChange) failed(ReadFailure.Changed) else null
        }

        is MissionAck -> refusalOf(message)?.let { failed(ReadFailure.Refused(it)) }

        else -> null
    }

    /** The step's wait passed without the answer asked for. */
    fun onSilence(state: State): Step = when (state) {
        is State.AskingCount -> if (state.attempt < ATTEMPTS) {
            askCount(target, state.copy(attempt = state.attempt + 1))
        } else {
            failed(state.refusal?.let(ReadFailure::Refused) ?: ReadFailure.NoAnswer)
        }

        is State.AskingItem -> if (state.attempt < ATTEMPTS) {
            askItem(target, state.copy(attempt = state.attempt + 1))
        } else {
            failed(ReadFailure.NoAnswer)
        }

        is State.Ended -> Step(state)
    }

    /** The whole download outlasted [readLimit]. */
    fun onReadLimit(): Step = failed(ReadFailure.NoAnswer)

    /** The sender refused a request: it never left. */
    fun onSendRefused(reason: NotSentReason): Step = failed(ReadFailure.NotSent(reason))

    private fun onCount(count: Int): Step = when {
        count <= HOME_ONLY -> complete(VehicleMission.Items(emptyList()))
        count > MAX_COUNT -> complete(VehicleMission.TooLong(count - 1))
        else -> askItem(target, State.AskingItem(count, items = emptyList(), attempt = 1))
    }

    private fun onItem(state: State.AskingItem, message: MissionItemInt): Step {
        val items = state.items + vehicleItemOf(message)
        return if (state.seq == state.count - 1) {
            complete(VehicleMission.Items(items))
        } else {
            askItem(target, State.AskingItem(state.count, items, attempt = 1))
        }
    }

    /** "0 on download from the vehicle to the GCS" (`opaque_id`, `common.xml`). */
    private fun complete(mission: VehicleMission) = Step(
        State.Ended(DownloadResult.Complete(mission)),
        MissionAck(
            targetSystem = target.value,
            targetComponent = MAV_COMP_ID_AUTOPILOT1,
            type = MAV_MISSION_ACCEPTED,
            missionType = MAV_MISSION_TYPE_MISSION,
            opaqueId = 0,
        ),
    )

    companion object {

        /** Each request is sent at most this many times, as a command (ADR 0008): asking again changes nothing. */
        const val ATTEMPTS = 3

        /** The wait for each request's answer, as for a command (ADR 0008). */
        val ANSWER_TIMEOUT: Duration = 1.5.seconds

        /** A longer mission is no route of this app, and a forged count costs no memory (REQ-055, home included). */
        const val MAX_COUNT = RouteLimits.MAX_ITEMS + 1

        /** ArduPilot counts home as item 0; its clear leaves no item at all (#165). */
        private const val HOME_ONLY = 1
    }
}

/** Each item's share of the limit, the upload's: a link that could upload a route can read it back. */
private val PER_ITEM: Duration = 3.seconds

/**
 * The longest a download of [count] items, home included, may take from its first request (ADR 0010): 484.5 s for the
 * 160 items of REQ-055.
 */
internal fun readLimit(count: Int): Duration =
    MissionReadMachine.ANSWER_TIMEOUT * MissionReadMachine.ATTEMPTS + PER_ITEM * (count - 1)

private fun askCount(target: SystemId, state: MissionReadMachine.State.AskingCount) = MissionReadMachine.Step(
    state,
    MissionRequestList(target.value, MAV_COMP_ID_AUTOPILOT1, MAV_MISSION_TYPE_MISSION),
    MissionReadMachine.ANSWER_TIMEOUT,
)

private fun askItem(target: SystemId, state: MissionReadMachine.State.AskingItem) = MissionReadMachine.Step(
    state,
    MissionRequestInt(target.value, MAV_COMP_ID_AUTOPILOT1, state.seq, MAV_MISSION_TYPE_MISSION),
    MissionReadMachine.ANSWER_TIMEOUT,
)

private fun failed(failure: ReadFailure) =
    MissionReadMachine.Step(MissionReadMachine.State.Ended(DownloadResult.Failed(failure)))

private fun refusalOf(ack: MissionAck): MissionResult? {
    val isError = ack.missionType == MAV_MISSION_TYPE_MISSION && ack.type != MAV_MISSION_ACCEPTED
    return if (isError) missionResultOf(ack.type) else null
}
