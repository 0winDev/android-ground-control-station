package com.owindev.gcs.data.vehicle.command

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A route's start (ADR 0010): the vehicle's mission, read since it armed or read again, is waited for without the
 * sender's lock for at most [RouteStartGates.MAX_READ_AGE], then `MAV_CMD_MISSION_START` leaves once, only through
 * [RouteStartGates]. A wait that ends without a read leaves the gate to say why; RTL or land meanwhile cancel it before
 * anything is sent. It shows as [PendingState.Preparing] while it waits, and a key already changed ends it before
 * anything is read. Accepted is only its result once a later HEARTBEAT shows the vehicle armed.
 */
// One collaborator per step of the sequence; grouping them would only rename them.
@Suppress("LongParameterList")
internal class RouteStart @Inject constructor(
    private val exchange: CommandExchange,
    private val reads: MissionReadRepository,
    private val gates: RouteStartGates,
    private val keys: CommandKeys,
    private val vehicles: VehicleRepository,
    private val timeSource: TimeSource.WithComparableMarks,
) {

    /** Reads the mission a start would need, before one is asked for. */
    fun readMission() = reads.readAgain()

    fun refusalNow(key: CommandKey, route: Route, acknowledged: PreflightAcknowledgements): NotSentReason? =
        gates.refusalNow(key, route, acknowledged)

    // Each parameter is one part of the start; grouping them would only rename them.
    @Suppress("LongParameterList")
    suspend fun run(
        key: CommandKey,
        route: Route,
        acknowledged: PreflightAcknowledgements,
        onState: (PendingState) -> Unit,
        onLate: (CommandResult) -> Unit,
        onResult: (CommandResult) -> Unit,
    ) {
        val keyed = keys.keyedBy(key).routeTo(key.systemId)
        if (keyed is CommandRoute.Closed) {
            onResult(CommandResult.NotSent(keyed.reason))
            return
        }
        onState(PendingState.Preparing)
        if (!reads.read.value.serves(key)) reads.readAgain()
        withTimeoutOrNull(RouteStartGates.MAX_READ_AGE) {
            combine(reads.read, keys.commandKey) { read, current -> read to current }
                .first { (read, current) -> (read is MissionRead.Read && read.key == key) || current != key }
        }
        val routing = gates.routesFor(key, route, acknowledged)
        var acceptedAt: TimeMark? = null
        exchange.run(
            systemId = key.systemId,
            label = VehicleCommand.START_ROUTE.name,
            command = MISSION_START_COMMAND,
            onState = onState,
            routing = routing,
            onLate = { onLate(if (it == CommandResult.Accepted) CommandResult.AcceptedLate else it) },
        ) { result ->
            if (result == CommandResult.Accepted) acceptedAt = timeSource.markNow() else onResult(result)
        }
        acceptedAt?.let {
            onResult(if (showsArmedAfter(it, key)) CommandResult.Accepted else CommandResult.AcceptedNotArmed)
        }
    }

    /** Read on [key] recently enough for the gate, or being read now: the gate still judges its age at the send. */
    private fun MissionRead.serves(key: CommandKey): Boolean = when (this) {
        is MissionRead.Read -> this.key == key && startedAt.elapsedNow() <= RouteStartGates.MAX_READ_AGE
        is MissionRead.Unknown -> reason == UnknownReason.Reading
    }

    /**
     * What the first live HEARTBEAT after [answered] says; one from before it may hide a disarm, and one on another
     * key may be another vehicle's.
     */
    private suspend fun showsArmedAfter(answered: TimeMark, key: CommandKey): Boolean =
        withTimeoutOrNull(ARMED_CONFIRM_TIMEOUT) {
            vehicles.vehicles.first { known ->
                // The answer's age is read first, so a HEARTBEAT as old as the answer never passes for a newer one.
                val sinceAnswer = answered.elapsedNow()
                known[key.systemId]?.let {
                    it.origin == DataOrigin.LIVE && it.lastHeartbeat.elapsedNow() < sinceAnswer
                } == true
            }[key.systemId]?.state?.armed
        } == true && keys.currentKey == key

    companion object {
        /** Two HEARTBEAT periods (1 Hz) and some margin, as a take off waits for GUIDED. */
        val ARMED_CONFIRM_TIMEOUT: Duration = 2.5.seconds
    }
}
