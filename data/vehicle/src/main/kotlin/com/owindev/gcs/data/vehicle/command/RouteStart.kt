package com.owindev.gcs.data.vehicle.command

import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A route's start (ADR 0010): the vehicle's mission is read again, waited for without the sender's lock for at most
 * [RouteStartGates.MAX_READ_AGE], then `MAV_CMD_MISSION_START` leaves once, only through [RouteStartGates]. A wait that
 * ends without a read leaves the gate to say why; RTL or land meanwhile cancel it before anything is sent. It shows as
 * [PendingState.Preparing] while it waits, and a key already changed ends it before anything is read.
 */
internal class RouteStart @Inject constructor(
    private val exchange: CommandExchange,
    private val reads: MissionReadRepository,
    private val gates: RouteStartGates,
    private val keys: CommandKeys,
) {

    fun refusalNow(key: CommandKey, route: Route, acknowledged: PreflightAcknowledgements): NotSentReason? =
        gates.refusalNow(key, route, acknowledged)

    suspend fun run(
        key: CommandKey,
        route: Route,
        acknowledged: PreflightAcknowledgements,
        onState: (PendingState) -> Unit,
        onResult: (CommandResult) -> Unit,
    ) {
        val keyed = keys.keyedBy(key).routeTo(key.systemId)
        if (keyed is CommandRoute.Closed) {
            onResult(CommandResult.NotSent(keyed.reason))
            return
        }
        onState(PendingState.Preparing)
        reads.readAgain()
        withTimeoutOrNull(RouteStartGates.MAX_READ_AGE) {
            combine(reads.read, keys.commandKey) { read, current -> read to current }
                .first { (read, current) -> (read is MissionRead.Read && read.key == key) || current != key }
        }
        val routing = gates.routesFor(key, route, acknowledged)
        exchange.run(key.systemId, VehicleCommand.START_ROUTE.name, MISSION_START_COMMAND, onState, routing, onResult)
    }
}
