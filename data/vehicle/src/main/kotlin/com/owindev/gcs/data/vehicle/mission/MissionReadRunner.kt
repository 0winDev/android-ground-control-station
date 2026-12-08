package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.data.vehicle.mission.MissionReadMachine.State
import com.owindev.gcs.data.vehicle.mission.MissionReadMachine.Step
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Runs a [MissionReadMachine] to its result, timing its waits on [timeSource] (ADR 0010). */
internal class MissionReadRunner(private val timeSource: TimeSource.WithComparableMarks) {

    /**
     * Downloads [target]'s mission. [messages] is new for each download, open before it starts, and holds only what the
     * autopilot sent this GCS by the download's route; [send] is bounded in time and turns every transport failure into
     * [UploadSend.Refused]. Cancelling it stops it without a result.
     *
     * The caller marks the start before calling, and takes a [DownloadResult.Complete] only if no upload was admitted
     * and no new read asked for since: the last message can wait for the sender's lock after the mission was read.
     */
    suspend fun run(
        target: SystemId,
        send: suspend (MavlinkMessage) -> UploadSend,
        messages: ReceiveChannel<MavlinkMessage>,
    ): DownloadResult {
        val machine = MissionReadMachine(target)
        val start = timeSource.markNow()
        var step = machine.start()
        var deadline = start
        while (true) {
            val state = step.state
            val refused = step.send?.let { send(it) } as? UploadSend.Refused
            if (state is State.Ended) return state.result
            if (refused != null) {
                step = machine.onSendRefused(refused.reason)
                continue
            }
            step.wait?.let { deadline = timeSource.markNow() + it }
            // Asking for the count is bounded by its attempts.
            val limit = (state as? State.AskingItem)?.let { start + readLimit(it.count) }
            step = next(machine, state, deadline, limit, messages)
        }
    }

    private suspend fun next(
        machine: MissionReadMachine,
        state: State,
        deadline: ComparableTimeMark,
        limit: ComparableTimeMark?,
        messages: ReceiveChannel<MavlinkMessage>,
    ): Step {
        val limited = limit != null && limit < deadline
        val due = if (limit != null && limited) limit else deadline
        val received = withTimeoutOrNull(-due.elapsedNow()) { messages.receiveCatching() }
        // A closed channel answers nothing more: the wait still runs, so nothing is asked again at once.
        if (received?.isClosed == true) delay(-due.elapsedNow())
        val message = received?.getOrNull()
        return when {
            message != null -> machine.on(state, message) ?: Step(state)
            limited -> machine.onReadLimit()
            else -> machine.onSilence(state)
        }
    }
}
