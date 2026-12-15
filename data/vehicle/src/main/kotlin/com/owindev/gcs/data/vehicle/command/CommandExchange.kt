package com.owindev.gcs.data.vehicle.command

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandAck
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.link.isForThisGcs
import java.net.InetSocketAddress
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The ACK carries no sequence number (https://mavlink.io/en/services/command.html), so a matching ACK to an earlier
 * attempt also answers. Once an attempt has left, the command ends as no answer, never as not sent: the vehicle may
 * have executed it.
 */
internal class CommandExchange @Inject constructor(
    private val sender: GcsMessageSender,
    private val session: LinkSession,
    private val uplink: DefaultUplinkRepository,
    private val routes: CommandRoutes,
) {

    /**
     * After no answer, returns only after the late window, dropping any answer meanwhile (ADR 0008). [routing] is
     * checked before the command and under the sender's lock before every attempt; [onLate] is told each final answer
     * of that window, and nothing is sent for it.
     */
    // Each parameter is one part of the exchange; grouping them would only rename them.
    @Suppress("LongParameterList")
    suspend fun run(
        systemId: SystemId,
        label: String,
        command: MavCommand,
        onState: (PendingState) -> Unit,
        routing: CommandRoutes = routes,
        onLate: (CommandResult) -> Unit = {},
        onResult: (CommandResult) -> Unit,
    ) {
        val current = session.session.value
        when (val route = routing.routeTo(systemId)) {
            is CommandRoute.Closed -> onResult(CommandResult.NotSent(route.reason))

            is CommandRoute.Open -> coroutineScope {
                val request = Request(systemId, label, command, routing, onState, route.address)
                val acks = answersTo(request, route.address, current)
                val result = attempts(request, acks)
                // Marked before the late window opens, so a late answer is always taken after the mark, and only in
                // the session the command was sent in: a session that ended has reset the uplink.
                if (result.isUplinkEvidence && session.session.value == current) {
                    uplink.commandUnanswered(request.address)
                }
                onResult(result)
                if (result is CommandResult.NoAnswer) dropLateAnswers(request, acks, onLate)
                coroutineContext.cancelChildren()
            }
        }
    }

    /** Started before the first attempt is sent, so an answer faster than the send's return is not missed. */
    private fun CoroutineScope.answersTo(
        request: Request,
        address: InetSocketAddress,
        current: SessionId,
    ): ReceiveChannel<CommandAck> {
        val acks = Channel<CommandAck>(Channel.UNLIMITED)
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.messages.collect { received ->
                if (received.answers(request, address, current)) acks.trySend(received.message as CommandAck)
            }
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.session.first { it != current }
            acks.close()
        }
        return acks
    }

    private fun ReceivedMessage.answers(request: Request, address: InetSocketAddress, current: SessionId): Boolean {
        val ack = message as? CommandAck ?: return false
        return session == current &&
            systemId == request.systemId.value &&
            componentId == MAV_COMP_ID_AUTOPILOT1 &&
            sender == address &&
            ack.command == request.command.id &&
            ack.isForThisGcs() &&
            !request.routeReplaced()
    }

    private suspend fun attempts(request: Request, acks: ReceiveChannel<CommandAck>): CommandResult {
        val attempts = request.command.attempts
        for (attempt in 1..attempts) {
            request.onState(PendingState.Waiting(attempt))
            val result = attempt(request, attempt, acks)
            if (result != null) return result
        }
        return noAnswer(attempts, retriesStopped = null)
    }

    /** Sends the [attempt]th time and waits [ACK_TIMEOUT]: `null` when no answer came in time. */
    private suspend fun attempt(request: Request, attempt: Int, acks: ReceiveChannel<CommandAck>): CommandResult? {
        val sent = sender.send(commandLongOf(request.systemId, request.command, confirmation = attempt - 1)) {
            request.routeNow()
        }
        val received = if (sent == CommandSendResult.Sent) {
            withTimeoutOrNull(ACK_TIMEOUT) { acks.receiveCatching() }
        } else {
            null
        }
        val ack = received?.getOrNull()
        if (ack != null) uplink.commandAnswered(request.address)
        return when {
            sent is CommandSendResult.NotSent ->
                if (attempt == 1) CommandResult.NotSent(sent.reason) else noAnswer(attempt - 1, sent.reason)

            received == null -> null

            // The session changed: nothing more can answer.
            ack == null -> noAnswer(attempt, sessionEnded())

            ack.isInProgress -> awaitAfterInProgress(request, ack, acks, attempt)

            else -> ack.toResult()
        }
    }

    /** [IN_PROGRESS_TIMEOUT] counts from the first IN_PROGRESS, never extended by the next ones. */
    private suspend fun awaitAfterInProgress(
        request: Request,
        first: CommandAck,
        acks: ReceiveChannel<CommandAck>,
        attempts: Int,
    ): CommandResult {
        var closed = false
        val final = withTimeoutOrNull(IN_PROGRESS_TIMEOUT) {
            var ack: CommandAck? = first
            while (ack != null && ack.isInProgress) {
                request.onState(PendingState.InProgress(ack.percent))
                val next = acks.receiveCatching()
                closed = next.isClosed
                ack = next.getOrNull()
                if (ack != null) uplink.commandAnswered(request.address)
            }
            ack
        }
        val retriesStopped = if (closed) sessionEnded() else null
        return final?.toResult() ?: CommandResult.NoAnswer(attempts, startedByVehicle = true, retriesStopped)
    }

    /**
     * A command left without answer says something of the uplink only when nothing else explains it: not after an
     * IN_PROGRESS (the vehicle heard it) nor when the app stopped early because the link, the route, the session or
     * the confirmed connection ended; any other stop (a failed send, a check refusing a retry) still does.
     */
    private val CommandResult.isUplinkEvidence: Boolean
        get() = this is CommandResult.NoAnswer &&
            !startedByVehicle &&
            retriesStopped !in SILENCE_EXPLAINED

    private fun noAnswer(attempts: Int, retriesStopped: NotSentReason?) =
        CommandResult.NoAnswer(attempts, startedByVehicle = false, retriesStopped)

    private fun sessionEnded(): NotSentReason =
        if (session.session.value.origin == DataOrigin.REPLAY) NotSentReason.Replay else NotSentReason.LinkLost

    private suspend fun dropLateAnswers(
        request: Request,
        acks: ReceiveChannel<CommandAck>,
        onLate: (CommandResult) -> Unit,
    ) {
        withTimeoutOrNull(request.command.lateWindow) {
            for (ack in acks) {
                uplink.commandAnswered(request.address)
                Log.w(TAG, "${request.label} to system ${request.systemId.value}: late answer ${ack.result} dropped")
                if (!ack.isInProgress) onLate(ack.toResult())
            }
        }
    }

    private class Request(
        val systemId: SystemId,
        val label: String,
        val command: MavCommand,
        val routing: CommandRoutes,
        val onState: (PendingState) -> Unit,
        /** The route the command left by; its answers come only from there. */
        val address: InetSocketAddress,
    ) {

        /** The command's route now: open only to the address its answers are taken from. */
        fun routeNow(): CommandRoute = when (val route = routing.routeTo(systemId)) {
            is CommandRoute.Open ->
                if (route.address == address) route else CommandRoute.Closed(NotSentReason.RouteChanged)

            is CommandRoute.Closed -> route
        }

        /**
         * Whether the route the command left by was replaced or doubted since (REQ-051): its answers then answer
         * nothing. The other checks, such as the pre-flight veto before a take off's second step, never drop an
         * answer already due.
         */
        fun routeReplaced(): Boolean = when (val route = routeNow()) {
            is CommandRoute.Open -> false
            is CommandRoute.Closed -> route.reason in ROUTE_REPLACED
        }
    }

    companion object {
        private val ROUTE_REPLACED: Set<NotSentReason> = setOf(NotSentReason.KeyChanged, NotSentReason.RouteChanged)

        /** Per attempt (ADR 0008): SITL answered in 6–27 ms (#36), with room for a radio link's round trip. */
        val ACK_TIMEOUT: Duration = 1.5.seconds

        /** From the first `MAV_RESULT_IN_PROGRESS` to the final ACK (ADR 0008). */
        val IN_PROGRESS_TIMEOUT: Duration = 10.seconds

        /** How long a command without answer is still listened for, and the same command refused (ADR 0008). */
        val LATE_WINDOW: Duration = 1.5.seconds

        /**
         * Arm's and take off's late window (ADR 0008): an earlier one's late FAILED taken as a new one's answer would
         * read "rejected" while the new one arms the vehicle or takes off. Refusing it for 10 s covers round trips up to
         * 11.5 s.
         */
        val DANGEROUS_LATE_WINDOW: Duration = 10.seconds

        /**
         * The app stopped retrying because the link, the session, the route or the confirmed connection ended: that
         * explains the silence.
         */
        private val SILENCE_EXPLAINED =
            setOf(NotSentReason.LinkLost, NotSentReason.Replay, NotSentReason.RouteChanged, NotSentReason.KeyChanged)

        private const val TAG = "CommandExchange"
    }
}
