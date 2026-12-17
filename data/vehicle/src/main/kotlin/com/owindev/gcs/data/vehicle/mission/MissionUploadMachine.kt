package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The upload of ADR 0010, one state and one transition per box and arrow of its diagram. It only decides: the caller
 * sends [Step.send], waits [Step.wait] and hands back what the vehicle sent, from this upload's route only.
 */
internal class MissionUploadMachine(private val plan: MissionUploadPlan) {

    sealed interface State {

        /** The [attempt]th MISSION_COUNT was asked for. */
        data class SendingCount(val attempt: Int) : State

        /**
         * [highest] is the highest seq the vehicle asked for, [sent] whether its item was asked to be sent, and [asked]
         * the seq of the item this step sends.
         */
        data class Transferring(val highest: Int, val sent: Boolean, val asked: Int = highest) : State

        /**
         * The upload ended with [result] while the vehicle may still be receiving: nothing more is sent or taken, and
         * [result] comes once the vehicle has given up.
         */
        data class Outwaiting(val result: UploadResult) : State

        /**
         * The [attempt]th MISSION_CLEAR_ALL was asked for after [result], a failure that may have changed the
         * vehicle's mission; its clear is said once this one ends. [refusal] is the first refusal of this attempt,
         * final only if no ACCEPTED comes within its wait.
         */
        data class Clearing(val attempt: Int, val result: UploadResult, val refusal: MissionResult? = null) : State

        data class Ended(val result: UploadResult) : State
    }

    /**
     * What to do on entering [state]: send [send] if any, then wait [wait] for the vehicle, a new wait replacing the
     * running one; `null` keeps the running one, or none once [State.Ended].
     */
    data class Step(val state: State, val send: MavlinkMessage? = null, val wait: Duration? = null)

    fun start(): Step = Step(State.SendingCount(attempt = 1), plan.countMessage(), COUNT_TIMEOUT)

    /** `null` for a message that is no part of an upload, such as telemetry: it never restarts a wait. */
    fun on(state: State, message: MavlinkMessage): Step? = when (message) {
        is MissionRequest -> onRequest(state, message.seq, message.missionType)

        is MissionRequestInt -> onRequest(state, message.seq, message.missionType)

        is MissionAck -> when {
            message.missionType != MAV_MISSION_TYPE_MISSION -> null
            state is State.SendingCount -> onCountAck(state, message.type)
            state is State.Transferring -> onTransferAck(state, message.type)
            state is State.Clearing -> onClearAck(state, message.type)
            else -> null
        }

        else -> null
    }

    /** The step's wait passed with nothing this upload takes. */
    fun onSilence(state: State): Step = when (state) {
        is State.SendingCount -> if (state.attempt < COUNT_ATTEMPTS) {
            val attempt = state.attempt + 1
            Step(State.SendingCount(attempt), plan.countMessage(), countWait(attempt))
        } else {
            end(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(plan.count)))
        }

        is State.Transferring -> end(noAnswer(stoppedBy = null, partial(state, plan.count)))

        is State.Outwaiting -> end(state.result)

        is State.Clearing -> when {
            state.refusal != null -> cleared(state, MissionClear.Refused(state.refusal))

            state.attempt < CLEAR_ATTEMPTS ->
                Step(State.Clearing(state.attempt + 1, state.result), plan.clearMessage(), CLEAR_TIMEOUT)

            else -> cleared(state, MissionClear.NoAnswer(stoppedBy = null))
        }

        is State.Ended -> Step(state)
    }

    /** The sender refused the message [state]'s step asked for: it never left. */
    fun onSendRefused(state: State, reason: NotSentReason): Step = when (state) {
        is State.SendingCount -> if (state.attempt == 1) {
            end(UploadResult.NotSent(UploadNotSentReason.Refused(reason)))
        } else {
            outwait(noAnswer(reason, OnBoardMission.PreviousCut(plan.count)))
        }

        // A refused repeat of an earlier item leaves the highest one as sent as it was.
        is State.Transferring -> {
            val sent = state.sent && state.asked != state.highest
            outwait(noAnswer(reason, partial(state.copy(sent = sent), plan.count)))
        }

        is State.Clearing -> if (state.attempt == 1) {
            cleared(state, MissionClear.NotSent(reason))
        } else {
            cleared(state, MissionClear.NoAnswer(reason))
        }

        is State.Outwaiting, is State.Ended -> Step(state)
    }

    /**
     * The whole upload outlasted [uploadLimit]: requests or `INVALID_SEQUENCE` that kept coming, forged if no key
     * signs, no longer keep it open. The clear is bounded by its own attempts instead.
     */
    fun onUploadLimit(state: State): Step = when (state) {
        is State.SendingCount -> outwait(
            noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(plan.count)),
        )

        is State.Transferring -> outwait(noAnswer(stoppedBy = null, partial(state, plan.count)))

        is State.Outwaiting, is State.Clearing, is State.Ended -> Step(state)
    }

    /**
     * The sender stopped the upload for [reason] between sends. The clear ends only on a [CLEAR_STOPS] reason: after
     * an operator's stop or an upload gate it still removes a partial mission (ADR 0010).
     */
    fun onStop(state: State, reason: NotSentReason): Step = when (state) {
        is State.SendingCount -> outwait(noAnswer(reason, OnBoardMission.PreviousCut(plan.count)))

        is State.Transferring -> outwait(noAnswer(reason, partial(state, plan.count)))

        is State.Clearing -> if (reason in CLEAR_STOPS) {
            cleared(state, state.refusal?.let(MissionClear::Refused) ?: MissionClear.NoAnswer(reason))
        } else {
            Step(state)
        }

        is State.Outwaiting, is State.Ended -> Step(state)
    }

    private fun onRequest(state: State, seq: Int, missionType: Int): Step? {
        val stored = when (state) {
            is State.SendingCount -> OnBoardMission.PreviousCut(plan.count)
            is State.Transferring -> partial(state, plan.count)
            is State.Outwaiting, is State.Clearing, is State.Ended -> return null
        }
        return when {
            // The vehicle may still be receiving this upload: it is outwaited before the result.
            missionType != MAV_MISSION_TYPE_MISSION ->
                outwait(failed(BadRequest.OtherMissionType(missionType), stored))

            seq !in plan.items.indices -> outwait(failed(BadRequest.OutOfRange(seq), stored))

            else -> {
                val highest = if (state is State.Transferring) maxOf(state.highest, seq) else seq
                val sent = if (state is State.Transferring && seq < state.highest) state.sent else true
                Step(State.Transferring(highest, sent, asked = seq), plan.items[seq], SILENCE_TIMEOUT)
            }
        }
    }

    private fun onCountAck(state: State.SendingCount, type: Int): Step? = when (type) {
        // A count is never accepted before its items, and it draws no INVALID_SEQUENCE: not this upload's.
        MAV_MISSION_ACCEPTED, MAV_MISSION_INVALID_SEQUENCE -> null

        // The vehicle gave up on a count that reached it, so it cut its mission (`MissionItemProtocol::update`).
        MAV_MISSION_OPERATION_CANCELLED ->
            end(rejected(MissionResult.OPERATION_CANCELLED, OnBoardMission.PreviousCut(plan.count)))

        // Refused before `truncate` (`handle_mission_count`); a later count may have reached the vehicle after the one
        // refused, so its refusal can come while the vehicle receives.
        else -> if (state.attempt == 1) {
            end(rejected(missionResultOf(type), OnBoardMission.Previous))
        } else {
            outwait(rejected(missionResultOf(type), OnBoardMission.PreviousCut(plan.count)))
        }
    }

    private fun onTransferAck(state: State.Transferring, type: Int): Step? = when (type) {
        MAV_MISSION_ACCEPTED ->
            if (state.highest == plan.count - 1 && state.sent) end(UploadResult.Accepted) else null

        // ArduPilot answers an item it did not ask for with it and goes on (`MissionItemProtocol.cpp`).
        MAV_MISSION_INVALID_SEQUENCE -> Step(state, wait = SILENCE_TIMEOUT)

        // The vehicle's own timeout: the item sent before its silence may be stored.
        MAV_MISSION_OPERATION_CANCELLED ->
            end(rejected(MissionResult.OPERATION_CANCELLED, partial(state, plan.count)))

        // A refused item ends the upload unstored (`handle_mission_item`).
        else -> end(
            rejected(
                missionResultOf(type),
                OnBoardMission.Partial(state.highest..state.highest, plan.count),
            ),
        )
    }

    /**
     * Ends with [result], after clearing the vehicle's mission when the failure may have left more than its previous
     * one (ADR 0010): an outwaited result comes once the vehicle has stopped receiving, so the clear meets no upload.
     */
    private fun end(result: UploadResult): Step = if (result.mayHoldMoreThanPrevious()) {
        Step(State.Clearing(attempt = 1, result), plan.clearMessage(), CLEAR_TIMEOUT)
    } else {
        Step(State.Ended(result))
    }

    companion object {

        /**
         * Why a clear stops: its message could no longer reach the vehicle, or could reach another one. A key change
         * comes with a LOST, a new session or a reboot: the read-back before a start covers what it leaves (ADR 0010).
         */
        val CLEAR_STOPS: Set<NotSentReason> = setOf(
            NotSentReason.LinkLost,
            NotSentReason.Replay,
            NotSentReason.NotActiveVehicle,
            NotSentReason.RouteChanged,
            NotSentReason.KeyChanged,
        )

        /** MISSION_CLEAR_ALL is sent at most this many times, like RTL and land (ADR 0008): clearing again is safe. */
        const val CLEAR_ATTEMPTS = 3

        /** The wait for each clear's MISSION_ACK, as for a command (ADR 0008). */
        val CLEAR_TIMEOUT: Duration = 1.5.seconds

        /** MISSION_COUNT is sent at most this many times (ADR 0010). */
        const val COUNT_ATTEMPTS = 3

        /** The wait after each count but the last, as for a command (ADR 0008). */
        val COUNT_TIMEOUT: Duration = 1.5.seconds

        /**
         * ArduPilot's 8 s (`upload_timeout_ms`, `MissionItemProtocol.h`) plus 1 s for the round trip: every result
         * comes once the vehicle has stopped receiving.
         */
        val SILENCE_TIMEOUT: Duration = 9.seconds

        /** The last count is outwaited like any silence, since a count that arrived starts the vehicle's 8 s. */
        fun countWait(attempt: Int): Duration = if (attempt < COUNT_ATTEMPTS) COUNT_TIMEOUT else SILENCE_TIMEOUT
    }
}

internal const val MAV_MISSION_ACCEPTED = 0
private const val MAV_MISSION_ERROR = 1
private const val MAV_MISSION_UNSUPPORTED = 3
private const val MAV_MISSION_INVALID_SEQUENCE = 13
private const val MAV_MISSION_DENIED = 14
private const val MAV_MISSION_OPERATION_CANCELLED = 15

/** The longest the count can take: every attempt unanswered (1.5 s, 1.5 s, then 9 s). */
private val COUNT_PHASE: Duration =
    MissionUploadMachine.COUNT_TIMEOUT * (MissionUploadMachine.COUNT_ATTEMPTS - 1) +
        MissionUploadMachine.SILENCE_TIMEOUT

/**
 * Each item's share of the limit: three of the vehicle's own requests for it, which SITL sent 0.98 to 1.06 s apart
 * (#151), so two lost exchanges per item on average, or a link 3 s slow per round trip.
 */
private val PER_ITEM: Duration = 3.seconds

/**
 * The longest an upload of [count] items may take before the vehicle is outwaited and it ends as no answer (ADR
 * 0010): 12 s for the count, then [PER_ITEM] for each item, home included, so 495 s for the 160 items of REQ-055.
 */
internal fun uploadLimit(count: Int): Duration = COUNT_PHASE + PER_ITEM * count

/** Asking for seq [State.Transferring.highest] means every item before it is stored; the one sent may be too. */
private fun partial(state: MissionUploadMachine.State.Transferring, count: Int): OnBoardMission.Partial {
    val atMost = if (state.sent) state.highest + 1 else state.highest
    return OnBoardMission.Partial(state.highest..atMost, count)
}

private fun outwait(result: UploadResult) = MissionUploadMachine.Step(
    MissionUploadMachine.State.Outwaiting(result),
    wait = MissionUploadMachine.SILENCE_TIMEOUT,
)

/** Only `mission_type` 0 reaches here: an ACK for the fence or the rally points never answers this clear. */
private fun onClearAck(state: MissionUploadMachine.State.Clearing, type: Int): MissionUploadMachine.Step? =
    when (type) {
        MAV_MISSION_ACCEPTED -> cleared(state, MissionClear.Cleared)

        // `ERROR` when `AP_Mission::clear` refuses, `DENIED` (then `ERROR`) while another system uploads,
        // `UNSUPPORTED` for a mission type without protocol (`MissionItemProtocol.cpp`, `GCS_Common.cpp`). A late
        // `ERROR` to an item sent twice comes the same way (`handle_mission_item_int`), so the first refusal is kept
        // and the wait runs on: an ACCEPTED within it still wins.
        MAV_MISSION_ERROR, MAV_MISSION_DENIED, MAV_MISSION_UNSUPPORTED ->
            if (state.refusal == null) MissionUploadMachine.Step(state.copy(refusal = missionResultOf(type))) else null

        else -> null
    }

private fun cleared(state: MissionUploadMachine.State.Clearing, clear: MissionClear) =
    MissionUploadMachine.Step(MissionUploadMachine.State.Ended(state.result.withClear(clear)))
