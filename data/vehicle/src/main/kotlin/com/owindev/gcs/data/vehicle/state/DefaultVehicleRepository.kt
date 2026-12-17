package com.owindev.gcs.data.vehicle.state

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.time.atLeastRecheck
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.RouteAcceptance
import com.owindev.gcs.core.domain.vehicle.command.RouteOffer
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.GcsHeartbeatSender
import com.owindev.gcs.data.vehicle.link.LINK_STOP_TIMEOUT
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import com.owindev.gcs.data.vehicle.message.MessageStore
import com.owindev.gcs.data.vehicle.parameter.BatteryParameterRequester
import com.owindev.gcs.data.vehicle.parameter.ParameterStore
import com.owindev.gcs.data.vehicle.signing.LaggingClockRequester
import com.owindev.gcs.data.vehicle.telemetry.TelemetryRequester
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import java.net.InetSocketAddress
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingCommand
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps every vehicle heard on the shared [LinkSession], keyed by system ID (REQ-016), and watches each
 * one's link (REQ-017, REQ-019).
 *
 * Six jobs in the application scope, all started on first use:
 * - the **listener** collects HEARTBEATs only while [vehicles] is observed (plus [LINK_STOP_TIMEOUT]),
 *   so the socket is not kept open for nobody. It also keeps every vehicle's telemetry in the
 *   [TelemetryStore] (REQ-026), marked on arrival with the same clock as the HEARTBEATs;
 * - the **watchdog** owns the map and the per-vehicle timers, and runs for as long as the app does. A
 *   vehicle therefore goes [VehicleLink.LOST] on time even when nobody observes it, when the transport
 *   fails or when the message flow ends: it can never be left [VehicleLink.CONNECTED] without HEARTBEATs,
 *   and a new observer never sees a stale CONNECTED;
 * - the **heartbeat** job ([GcsHeartbeatSender]) announces this GCS to the active vehicle, at the address
 *   its HEARTBEATs come from, only while that vehicle is CONNECTED (REQ-021): once it is lost, or the
 *   socket closes because nobody observes the link, the vehicle stops hearing this GCS and its own GCS
 *   failsafe can act. It only reads the current state, so it never keeps the link open by itself;
 * - the **telemetry** job ([TelemetryRequester]) asks the active vehicle for its telemetry each time it
 *   becomes CONNECTED (REQ-023), and never any other system ID. The watchdog tells it of every change of the
 *   active vehicle's link, in order, so a LOST followed at once by a CONNECTED still starts a new round, and
 *   of a reboot the store detects while it stays CONNECTED, since the autopilot has forgotten the intervals
 *   (REQ-033). It only listens for answers while it is waiting for one;
 * - the **parameter** job ([BatteryParameterRequester]) reads the active vehicle's battery parameters on the same
 *   changes (REQ-028), from the answers the listener keeps in the [ParameterStore];
 * - the **lagging clock** job ([LaggingClockRequester]) is the only one that writes to a vehicle not CONNECTED
 *   (REQ-066), and only signed.
 *
 * The [activeSystemId] is the [ActiveVehicle] the link pinned with the first vehicle heard, and stays so (REQ-020);
 * the others are kept in the map like any vehicle, never merged into it.
 *
 * Commands take one route (REQ-043, REQ-051, [routeTo]): the address of the active vehicle's first live HEARTBEAT in
 * the session ([ActiveRoute]). While its HEARTBEATs come from another address too, or only from another one, as from a
 * forger with its system ID (`docs/security.md`, N-2), no command goes anywhere, until the operator accepts the only
 * new one ([acceptRoute]). Answers count as uplink evidence only from the route commands take at that moment.
 *
 * The watchdog is the only writer: HEARTBEATs and timeouts reach it as events through one channel and
 * are handled one at a time, so no state is shared between threads. Vehicles are never removed: a lost
 * one keeps its last known state and comes back CONNECTED with its next HEARTBEAT.
 *
 * If the watchdog ever stops (an unexpected exception, or its scope being cancelled), it fails safe: every
 * vehicle goes LOST and the listener stops. An unexpected exception then reaches the application scope,
 * which has no handler, so the process crashes on purpose rather than keep showing links nobody watches.
 *
 * A replay (REQ-037) is a session of its own, and so is the live link from when a signing key becomes active (REQ-067):
 * when the link's [LinkSession.session] changes, the watchdog forgets every vehicle, timer, address and request target,
 * and the stores their telemetry, messages and parameters, so nothing live shows in a replay, nor one replay in the
 * next, nor a replay after it, nor what came without the key after it, but for the active vehicle, LOST; a message from
 * another session is dropped. The heartbeat, telemetry and parameter jobs only run on the live link, and only the live
 * active vehicle is ever a request target, so a replay never transmits.
 *
 * Time comes from the injected [timeSource]; on a device it keeps counting while the CPU sleeps, so a
 * vehicle's age is right after waking. Timers use coroutine `delay`, which pauses during sleep, so the
 * LOST transition itself can lag by up to one timeout after the device wakes.
 */
// One collaborator per job above, plus the store the listener fills and the pin; grouping them would only hide that.
@Suppress("LongParameterList")
@Singleton
internal class DefaultVehicleRepository @Inject constructor(
    private val session: LinkSession,
    private val timeSource: TimeSource.WithComparableMarks,
    private val rule: LinkLossRule,
    private val heartbeatSender: GcsHeartbeatSender,
    private val uplink: DefaultUplinkRepository,
    private val telemetryRequester: TelemetryRequester,
    private val parameterRequester: BatteryParameterRequester,
    private val laggingClockRequester: LaggingClockRequester,
    private val telemetryStore: TelemetryStore,
    private val messageStore: MessageStore,
    private val parameterStore: ParameterStore,
    private val activeVehicle: ActiveVehicle,
    @param:ApplicationScope private val scope: CoroutineScope,
) : VehicleRepository,
    CommandKeys,
    CommandRouteRepository {

    private val mutableVehicles = MutableStateFlow<Map<SystemId, Vehicle>>(emptyMap())
    private val events = Channel<Event>(Channel.UNLIMITED)

    private val activeLinkChanges = ActiveLinkChanges()
    private val telemetryTargets = activeLinkChanges.newConsumer()
    private val parameterTargets = activeLinkChanges.newConsumer()

    /** Where each vehicle's last HEARTBEAT came from; written only by the watchdog. */
    @Volatile
    private var addresses: Map<SystemId, InetSocketAddress> = emptyMap()

    private val activeRoute = ActiveRoute(rule, activeVehicle, activeLinkChanges, uplink)

    /** Whether the listener holds the link open right now; written only by the listener. */
    @Volatile
    private var listening = false

    override val vehicles: StateFlow<Map<SystemId, Vehicle>> by lazy {
        scope.launch { watch() }
        scope.launch { listenWhileObserved() }
        scope.launch { session.session.collect { current -> events.send(Event.SessionChanged(current)) } }
        scope.launch { whileLive { heartbeatSender.run(::activeAddressWhileConnected) } }
        scope.launch { whileLive { telemetryRequester.run(telemetryTargets, ::activeHeardNow) } }
        scope.launch { whileLive { parameterRequester.run(parameterTargets, ::activeHeardNow) } }
        // Not stopped by a replay, or its pause between reads would start again: no live frame comes meanwhile.
        scope.launch { laggingClockRequester.run() }
        mutableVehicles.asStateFlow()
    }

    private suspend fun whileLive(job: suspend () -> Unit) {
        session.session.map { it.origin }.distinctUntilChanged().collectLatest { origin ->
            if (origin == DataOrigin.LIVE) job()
        }
    }

    /** The active vehicle's current connection ([ActiveLinkChanges.connection]), for the pre-flight check. */
    val activeConnection: Long
        get() = activeLinkChanges.connection

    override val commandKey: StateFlow<CommandKey?> =
        combine(session.session, activeVehicle.systemId, activeLinkChanges.connections) { _, _, _ -> currentKey }
            .stateIn(scope, SharingStarted.Eagerly, currentKey)

    /** REQ-050: a replay has no key, so nothing confirmed during one is ever current. */
    override val currentKey: CommandKey?
        get() = activeVehicle.systemId.value
            ?.takeIf { session.session.value.origin == DataOrigin.LIVE }
            ?.let { CommandKey(it, activeLinkChanges.connection) }

    /** One value with its key (#72): published from the pin and the key the watchdog wrote. */
    override val route: StateFlow<VehicleRoute?> =
        combine(activeRoute.pin, commandKey) { pin, key -> key?.let { pin?.toVehicleRoute(it) } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** Answered by the watchdog, the only writer; [RouteAcceptance.Outdated] once it has stopped. */
    override suspend fun acceptRoute(offer: RouteOffer): RouteAcceptance {
        val reply = CompletableDeferred<RouteAcceptance>()
        if (events.trySend(Event.AcceptRoute(offer, reply)).isFailure) return RouteAcceptance.Outdated
        return reply.await()
    }

    override val activeSystemId: StateFlow<SystemId?> by lazy {
        // Starts the jobs: the active vehicle comes from the same HEARTBEATs as the map.
        vehicles
        activeVehicle.systemId
    }

    private suspend fun listenWhileObserved() {
        SharingStarted.WhileSubscribed(LINK_STOP_TIMEOUT)
            .command(mutableVehicles.subscriptionCount)
            .distinctUntilChanged()
            .collectLatest { command ->
                listening = command == SharingCommand.START
                if (listening) {
                    session.messages.collect { received ->
                        // Marked on arrival, not when the watchdog gets to it.
                        val at = timeSource.markNow()
                        messageStore.record(received, at)
                        parameterStore.record(received)
                        if (telemetryStore.record(received, at)) {
                            messageStore.rebooted(SystemId(received.systemId), received.session)
                            parameterStore.rebooted(SystemId(received.systemId), received.session)
                            events.send(Event.Rebooted(SystemId(received.systemId), received.session))
                        }
                        HeartbeatMapper.vehicleStateOf(received)?.let { state ->
                            events.send(Event.Heard(state, at, received.sender, received.session))
                        }
                    }
                }
            }
    }

    // One branch per event the watchdog handles; splitting them would hide that it is the only writer.
    @Suppress("CyclomaticComplexMethod")
    private suspend fun watch() = coroutineScope {
        val timers = mutableMapOf<SystemId, Job>()
        // Where the store starts too: a session that began before the watchdog did still arrives as a change.
        var current = FIRST_SESSION

        fun startTimer(systemId: SystemId, after: Duration) {
            timers.remove(systemId)?.cancel()
            timers[systemId] = launch {
                delay(after.atLeastRecheck())
                events.send(Event.TimedOut(systemId))
            }
        }

        try {
            for (event in events) {
                when (event) {
                    // Still in flight from the session before: it belongs to nothing shown now.
                    is Event.Heard -> if (event.session == current) {
                        val systemId = event.state.systemId
                        val elapsed = event.at.elapsedNow()
                        // Normally CONNECTED; LOST only if the watchdog got to this HEARTBEAT after the
                        // timeout had already passed, so a late event never flashes CONNECTED.
                        val link = rule.linkAfter(elapsed)
                        activeRoute.heard(systemId, event.session.origin, event.sender, event.at)
                        addresses += systemId to event.sender
                        update(systemId, Vehicle(event.state, link, event.at, origin = event.session.origin))
                        if (link == VehicleLink.CONNECTED) {
                            startTimer(systemId, rule.timeout - elapsed)
                        } else {
                            timers.remove(systemId)?.cancel()
                        }
                    }

                    is Event.TimedOut -> {
                        val vehicle = mutableVehicles.value[event.systemId] ?: continue
                        val elapsed = vehicle.lastHeartbeat.elapsedNow()
                        when {
                            vehicle.link == VehicleLink.LOST -> Unit

                            // The timeout is the only rule; a timer that fired early is simply restarted.
                            rule.linkAfter(elapsed) == VehicleLink.CONNECTED ->
                                startTimer(event.systemId, rule.timeout - elapsed)

                            else -> update(event.systemId, vehicle.copy(link = VehicleLink.LOST))
                        }
                    }

                    is Event.Rebooted -> requestAgainAfterReboot(event, current)

                    is Event.SessionChanged -> current = changeSession(from = current, to = event.session, timers)

                    is Event.AcceptRoute -> {
                        val lastSender = addresses[event.offer.key.systemId]
                        event.reply.complete(activeRoute.accept(event.offer, currentKey, lastSender))
                    }
                }
            }
        } finally {
            // Whatever stopped the watchdog (a bug, or the app scope being cancelled), nobody watches the
            // links any more, so no vehicle may stay CONNECTED. Closing the channel makes the listener
            // fail loudly instead of queueing HEARTBEATs that nobody will handle.
            events.close()
            mutableVehicles.update { vehicles ->
                vehicles.mapValues { (_, vehicle) -> vehicle.copy(link = VehicleLink.LOST) }
            }
            activeLinkChanges.close()
        }
    }

    /**
     * Forgets every vehicle, timer, address and telemetry of the session [from], if [to] is another one, and returns
     * the session now. Any request target still queued is dropped, so none outlives its session, and the telemetry job
     * is told no vehicle is to be asked. Only the watchdog calls it, and only it sends targets.
     */
    private fun changeSession(from: SessionId, to: SessionId, timers: MutableMap<SystemId, Job>): SessionId {
        if (to == from) return from
        timers.values.forEach(Job::cancel)
        timers.clear()
        addresses = emptyMap()
        activeRoute.reset()
        // A key that becomes active keeps the active vehicle, LOST, until its signed HEARTBEAT: gone, it would end the
        // background link and let a replay start, as if there had never been one.
        val sameLink = from.origin == DataOrigin.LIVE && to.origin == DataOrigin.LIVE
        mutableVehicles.update { vehicles ->
            vehicles.filterKeys { sameLink && it == activeVehicle.systemId.value }
                .mapValues { (_, vehicle) -> vehicle.copy(link = VehicleLink.LOST) }
        }
        telemetryStore.startSession(to)
        messageStore.startSession(to)
        parameterStore.startSession(to)
        activeLinkChanges.restart()
        return to
    }

    /**
     * Writes [vehicle] and tells the telemetry job if the active vehicle's link changed; a LOST also ends what was
     * observed of the uplink (REQ-045), however briefly it lasts. Only the watchdog calls it, after writing the
     * vehicle's address.
     */
    private fun update(systemId: SystemId, vehicle: Vehicle) {
        // A timer run late (#12) misses a LOST the HEARTBEAT gap proves: recorded before this HEARTBEAT.
        rule.lostInGap(mutableVehicles.value[systemId], vehicle)?.let { lost -> update(systemId, lost) }
        val before = mutableVehicles.value[systemId]?.link ?: VehicleLink.LOST
        // Only the live vehicle is ever asked for anything: a replayed one has no address to send to.
        val activeLinkChanged =
            systemId == activeVehicle.systemId.value && vehicle.origin == DataOrigin.LIVE && vehicle.link != before
        // Before the vehicle shows CONNECTED, so the pre-flight check never pairs it with the connection before.
        if (activeLinkChanged) activeLinkChanges.nextConnection()
        mutableVehicles.value += systemId to vehicle
        if (activeLinkChanged) {
            val target = if (vehicle.link == VehicleLink.CONNECTED) {
                VehicleTarget(systemId, addresses.getValue(systemId))
            } else {
                uplink.reset()
                null
            }
            activeLinkChanges.announce(target)
        }
    }

    /**
     * Tells the telemetry job to start a new round if the [reboot] is of the [current] session and the active vehicle,
     * CONNECTED; otherwise it gets one when it is CONNECTED again. Only the watchdog calls it.
     */
    private fun requestAgainAfterReboot(reboot: Event.Rebooted, current: SessionId) {
        // A reboot seen in the session before belongs to a vehicle nobody shows any more.
        if (reboot.session != current) return
        val systemId = reboot.systemId
        val vehicle = mutableVehicles.value[systemId]
        val connected = vehicle?.link == VehicleLink.CONNECTED && vehicle.origin == DataOrigin.LIVE
        if (systemId == activeVehicle.systemId.value && connected) {
            activeLinkChanges.announce(VehicleTarget(systemId, addresses.getValue(systemId)))
        }
    }

    /**
     * The active vehicle's address while it is CONNECTED, otherwise `null`. CONNECTED is checked twice, as
     * the HUD does: the watchdog's verdict and the rule applied to the age right now, because the watchdog's
     * timer can run late after the device sleeps (#12) and this GCS must not keep announcing itself then.
     */
    private fun activeAddressWhileConnected(): InetSocketAddress? {
        val systemId = activeVehicle.systemId.value
        val vehicle = systemId?.let(mutableVehicles.value::get)
        val connected = vehicle != null &&
            vehicle.origin == DataOrigin.LIVE &&
            vehicle.link == VehicleLink.CONNECTED &&
            rule.linkAfter(vehicle.lastHeartbeat.elapsedNow()) == VehicleLink.CONNECTED
        return if (connected) addresses[systemId] else null
    }

    /**
     * Whether the active vehicle is heard right now: the link is listened to and the vehicle is CONNECTED by
     * the same double check as [activeAddressWhileConnected]. The telemetry job asks before requesting a
     * silent stream again, so it never opens the socket again for nobody nor speaks to a vehicle the device
     * slept away from.
     */
    private fun activeHeardNow(): Boolean = listening && activeAddressWhileConnected() != null

    /** REQ-043. Read from any thread; only the watchdog writes what it reads. */
    override fun routeTo(systemId: SystemId): CommandRoute = when {
        session.session.value.origin != DataOrigin.LIVE -> CommandRoute.Closed(NotSentReason.Replay)
        systemId != activeVehicle.systemId.value -> CommandRoute.Closed(NotSentReason.NotActiveVehicle)
        !activeHeardNow() -> CommandRoute.Closed(NotSentReason.LinkLost)
        else -> activeRoute.check().toCommandRoute()
    }

    private sealed interface Event {
        data class Heard(
            val state: VehicleState,
            val at: ComparableTimeMark,
            val sender: InetSocketAddress,
            val session: SessionId,
        ) : Event

        data class TimedOut(val systemId: SystemId) : Event

        data class Rebooted(val systemId: SystemId, val session: SessionId) : Event

        data class SessionChanged(val session: SessionId) : Event

        data class AcceptRoute(val offer: RouteOffer, val reply: CompletableDeferred<RouteAcceptance>) : Event
    }
}

/** [before] as LOST when [heard] is CONNECTED but the gap between their HEARTBEATs passed the timeout. */
private fun LinkLossRule.lostInGap(before: Vehicle?, heard: Vehicle): Vehicle? {
    if (before == null || heard.link != VehicleLink.CONNECTED) return null
    val gap = before.lastHeartbeat.elapsedNow() - heard.lastHeartbeat.elapsedNow()
    return before.copy(link = VehicleLink.LOST).takeIf { linkAfter(gap) == VehicleLink.LOST }
}

private fun RouteCheck.toCommandRoute(): CommandRoute = when (this) {
    RouteCheck.None -> CommandRoute.Closed(NotSentReason.LinkLost)
    RouteCheck.Held -> CommandRoute.Closed(NotSentReason.RouteChanged)
    is RouteCheck.Open -> CommandRoute.Open(address)
}
