package com.owindev.gcs.data.vehicle.command

import android.util.Log
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingCommand
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.domain.vehicle.command.TakeOffAltitudeRule
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Each command runs in the application [scope], so cancelling its caller never stops it or its retries. Results are
 * logged with the system ID, never the vehicle's address (MASVS-PRIVACY).
 */
// One function per command, plus the upload and key admissions: they decide under the same lock, so they cannot move
// out. One collaborator per command that is a sequence of its own (take off, the route's start); grouping them would
// rename them.
@Suppress("TooManyFunctions", "LongParameterList")
@Singleton
internal class DefaultCommandRepository @Inject constructor(
    private val exchange: CommandExchange,
    private val takeOff: TakeOffSequence,
    private val routeStart: RouteStart,
    private val altitudeRule: TakeOffAltitudeRule,
    private val routes: CommandKeys,
    private val preflight: PreflightVeto,
    @param:ApplicationScope private val scope: CoroutineScope,
) : CommandRepository,
    UploadAdmission,
    KeyActionAdmission {

    private val lock = Any()

    /** The command sent or about to be; guarded by [lock]. */
    private var active: Request? = null

    /**
     * Each command whose late answer is still listened for after no answer, or a superseded take off's (ADR 0008), by
     * command, to its request or that take off's own token; guarded by [lock].
     */
    private val lateWindows = mutableMapOf<VehicleCommand, Any>()

    /** The running upload's token; guarded by [lock]. */
    private var upload: Any? = null

    /** The upload whose clear left without answer moments ago; guarded by [lock]. */
    private var clearWindow: Any? = null

    /** The key action running; guarded by [lock]. */
    private var keyAction: Any? = null

    /**
     * One token per arm, take off or start that ended after an attempt left, or per late answer to an arm, each held
     * for [KEY_HOLD] whatever the exchange still listens to; guarded by [lock].
     */
    private val keyHolds = mutableSetOf<Any>()

    /** The upload whose clear left without answer, while the vehicle may still be receiving; guarded by [lock]. */
    private var receivingWindow: Any? = null

    /** Moved under [lock] with [upload] and [receivingWindow]. */
    private val mutableUploading = MutableStateFlow(false)
    override val uploading: StateFlow<Boolean> = mutableUploading.asStateFlow()

    /** Moved under [lock] with [active], [lateWindows] and [keyHolds]. */
    private val mutableCommanding = MutableStateFlow(false)
    override val commanding: StateFlow<Boolean> = mutableCommanding.asStateFlow()

    override val commandKey: StateFlow<CommandKey?> = routes.commandKey

    private val mutablePending = MutableStateFlow<PendingCommand?>(null)
    override val pending: StateFlow<PendingCommand?> = mutablePending.asStateFlow()

    override suspend fun arm(key: CommandKey, acknowledged: PreflightAcknowledgements): CommandResult = submit(
        Request(key.systemId, VehicleCommand.ARM) { onState, onResult ->
            val vetoed = routes.keyedBy(key).vetoedBy { preflight.refusalToArm(it, acknowledged) }
            exchange.run(
                key.systemId,
                VehicleCommand.ARM.name,
                ARM_COMMAND,
                onState,
                vetoed,
                onLate = { holdKeyActions() },
            ) { result ->
                // ArduCopter disarms about 10 s after arming on the ground, and a long mission takes half of that.
                if (result == CommandResult.Accepted) routeStart.readMission()
                onResult(result)
            }
        },
    )

    override suspend fun returnToLaunch(key: CommandKey): CommandResult =
        submit(key, VehicleCommand.RETURN_TO_LAUNCH, RETURN_TO_LAUNCH_COMMAND)

    override suspend fun land(key: CommandKey): CommandResult = submit(key, VehicleCommand.LAND, LAND_COMMAND)

    override suspend fun takeOff(key: CommandKey, altitudeMetres: Float): CommandResult {
        if (!altitudeRule.isValid(altitudeMetres)) {
            val result = CommandResult.NotSent(NotSentReason.AltitudeOutOfRange)
            report(key.systemId, VehicleCommand.TAKE_OFF, result)
            return result
        }
        return submit(
            Request(key.systemId, VehicleCommand.TAKE_OFF) { onState, onResult ->
                takeOff.run(key.systemId, altitudeMetres, routes.keyedBy(key), onState, onResult)
            },
        )
    }

    override suspend fun startRoute(
        key: CommandKey,
        route: Route,
        acknowledged: PreflightAcknowledgements,
        onLateAnswer: (CommandResult) -> Unit,
    ): CommandResult = submit(
        Request(key.systemId, VehicleCommand.START_ROUTE) { onState, onResult ->
            routeStart.run(key, route, acknowledged, onState, onLateAnswer, onResult)
        },
    )

    override fun startRefusalNow(
        key: CommandKey,
        route: Route,
        acknowledged: PreflightAcknowledgements,
    ): NotSentReason? = synchronized(lock) { refusalToAdmit(VehicleCommand.START_ROUTE) }
        ?: routeStart.refusalNow(key, route, acknowledged)

    private suspend fun submit(key: CommandKey, command: VehicleCommand, mavCommand: MavCommand) = submit(
        Request(key.systemId, command) { onState, onResult ->
            exchange.run(key.systemId, command.name, mavCommand, onState, routes.keyedBy(key), onResult = onResult)
        },
    )

    private suspend fun submit(request: Request): CommandResult {
        request.job = scope.launch(start = CoroutineStart.LAZY) { run(request) }
        request.job.invokeOnCompletion { cause -> if (cause != null) request.result.completeExceptionally(cause) }
        when (val admission = synchronized(lock) { admit(request) }) {
            is Admission.Refused -> {
                request.job.cancel()
                val result = CommandResult.NotSent(admission.reason)
                report(request.systemId, request.command, result)
                return result
            }

            is Admission.Admitted -> admission.superseded?.let { superseded ->
                // Completed before the cancel, which would otherwise fail it.
                superseded.result.complete(CommandResult.Superseded)
                superseded.job.cancel()
                report(superseded.systemId, superseded.command, CommandResult.Superseded)
                admission.heldWindow?.let { token ->
                    scope.launch {
                        delay(CommandExchange.DANGEROUS_LATE_WINDOW)
                        synchronized(lock) {
                            lateWindows.remove(superseded.command, token)
                            publishHolds()
                        }
                    }
                }
            }
        }
        request.job.start()
        return request.result.await()
    }

    /** Called holding [lock]. */
    private fun refusalToAdmit(command: VehicleCommand): NotSentReason? {
        val current = active
        val supersedes = current == null || (command in INTERRUPTERS && current.command in INTERRUPTIBLE)
        return when {
            keyAction != null && command in KEY_HOLDING -> NotSentReason.KeyChanging
            upload != null && command !in INTERRUPTERS -> NotSentReason.UploadRunning
            command in lateWindows || !supersedes -> NotSentReason.Busy
            else -> null
        }
    }

    /** Called holding [lock]. */
    private fun admit(request: Request): Admission {
        refusalToAdmit(request.command)?.let { return Admission.Refused(it) }
        val current = active
        active = request
        mutablePending.value = null
        // A take off's or a start's late answer could otherwise answer the next one in flight: its window outlives it.
        val held = current?.takeIf { it.command in HELD_WINDOWS && it.attempted }
        val heldWindow = held?.let { superseded -> Any().also { token -> lateWindows[superseded.command] = token } }
        publishHolds()
        return Admission.Admitted(superseded = current, heldWindow = heldWindow)
    }

    private suspend fun run(request: Request) {
        try {
            request.action(
                { state ->
                    synchronized(lock) {
                        if (active === request) {
                            if (state != PendingState.Preparing) request.attempted = true
                            mutablePending.value = PendingCommand(request.systemId, request.command, state)
                        }
                    }
                },
                { result -> finish(request, result) },
            )
        } finally {
            synchronized(lock) {
                lateWindows.remove(request.command, request)
                // Only if the exchange failed before its result: never leave every later command refused as busy.
                if (active === request) {
                    active = null
                    mutablePending.value = null
                }
                publishHolds()
            }
        }
    }

    override fun refusalToUpload(): NotSentReason? = synchronized(lock) {
        when {
            keyAction != null -> NotSentReason.KeyChanging
            active == null && lateWindows.isEmpty() && upload == null && clearWindow == null -> null
            else -> NotSentReason.Busy
        }
    }

    override fun admitUpload(): Any? = synchronized(lock) {
        if (refusalToUpload() == null) Any().also { upload = it }.also { publishHolds() } else null
    }

    override fun uploadEnded(token: Any, clearUnanswered: Boolean) {
        synchronized(lock) {
            if (upload === token) upload = null
            if (clearUnanswered) {
                clearWindow = token
                receivingWindow = token
            }
            publishHolds()
        }
        if (clearUnanswered) {
            scope.launch {
                delay(CommandExchange.LATE_WINDOW)
                synchronized(lock) { if (clearWindow === token) clearWindow = null }
                delay(VEHICLE_RECEIVING - CommandExchange.LATE_WINDOW)
                synchronized(lock) {
                    if (receivingWindow === token) receivingWindow = null
                    publishHolds()
                }
            }
        }
    }

    override fun admitKeyAction(): Any? = synchronized(lock) {
        val held = upload != null || receivingWindow != null || commandHolds() || keyAction != null
        if (held) null else Any().also { keyAction = it }
    }

    override fun keyActionEnded(token: Any) {
        synchronized(lock) { if (keyAction === token) keyAction = null }
    }

    /** Called holding [lock]: an arm, take off or start waiting for its answer or within its late window. */
    private fun commandHolds(): Boolean =
        active?.command in KEY_HOLDING || lateWindows.keys.any { it in KEY_HOLDING } || keyHolds.isNotEmpty()

    /**
     * An accepted arm shows armed only on a later HEARTBEAT, and one without answer may still arm the vehicle: no key
     * action until [KEY_HOLD] has passed, even if a new session stopped listening for its answer.
     */
    private fun holdKeyActions() {
        val token = Any()
        synchronized(lock) {
            keyHolds += token
            publishHolds()
        }
        scope.launch {
            delay(KEY_HOLD)
            synchronized(lock) {
                keyHolds -= token
                publishHolds()
            }
        }
    }

    /** Called holding [lock]. */
    private fun publishHolds() {
        mutableUploading.value = upload != null || receivingWindow != null
        mutableCommanding.value = commandHolds()
    }

    private fun finish(request: Request, result: CommandResult) {
        synchronized(lock) {
            if (active !== request) return
            active = null
            mutablePending.value = null
            if (result.leftWithoutAnswer) lateWindows[request.command] = request
            publishHolds()
        }
        if (request.command in KEY_HOLDING && request.attempted) holdKeyActions()
        request.result.complete(result)
        report(request.systemId, request.command, result)
    }

    /** One command from [submit] to its result; [job] is set before anyone else sees it. */
    private class Request(
        val systemId: SystemId,
        val command: VehicleCommand,
        val action: suspend (onState: (PendingState) -> Unit, onResult: (CommandResult) -> Unit) -> Unit,
    ) {
        lateinit var job: Job
        val result = CompletableDeferred<CommandResult>()

        /** An attempt was about to leave, or left; guarded by [lock]. */
        var attempted = false
    }

    private sealed interface Admission {
        data class Refused(val reason: NotSentReason) : Admission

        data class Admitted(val superseded: Request?, val heldWindow: Any?) : Admission
    }

    private companion object {
        /**
         * RTL and land supersede RTL, land, take off and a route's start, even while the vehicle works on it; arm never
         * (ADR 0008).
         */
        val INTERRUPTERS = setOf(VehicleCommand.RETURN_TO_LAUNCH, VehicleCommand.LAND)
        val INTERRUPTIBLE = INTERRUPTERS + VehicleCommand.TAKE_OFF + VehicleCommand.START_ROUTE

        /**
         * After a clear without answer, ArduPilot may still be receiving for its 8 s (`upload_timeout_ms`,
         * `MissionItemProtocol.h`), and the read-back asks at once: no key action until then (#228).
         */
        val VEHICLE_RECEIVING: Duration = 8.seconds

        /** What may arm the vehicle, which would then ignore a key removed meanwhile (#242); RTL and land never wait. */
        val KEY_HOLDING = setOf(VehicleCommand.ARM, VehicleCommand.TAKE_OFF, VehicleCommand.START_ROUTE)

        /** As long as an answer may still come (ADR 0008), and longer than a HEARTBEAT showing it armed takes. */
        val KEY_HOLD: Duration = CommandExchange.DANGEROUS_LATE_WINDOW

        /** Superseded once an attempt left, they keep their 10 s late window (ADR 0008). */
        val HELD_WINDOWS = setOf(VehicleCommand.TAKE_OFF, VehicleCommand.START_ROUTE)

        /** Ended after an attempt left and before an answer, so its late answer is still listened for (ADR 0008). */
        val CommandResult.leftWithoutAnswer: Boolean
            get() = this is CommandResult.NoAnswer ||
                (this is CommandResult.ModeNotChanged && modeChange is CommandResult.NoAnswer)
    }
}

private const val TAG = "CommandRepository"

private fun report(systemId: SystemId, command: VehicleCommand, result: CommandResult) {
    val line = "$command to system ${systemId.value}: ${result.logged()}"
    if (result == CommandResult.Accepted) Log.i(TAG, line) else Log.w(TAG, line)
}

/** A refused route's violations by kind only: how far a waypoint is from home stays out of the log (MASVS-PRIVACY). */
private fun CommandResult.logged(): String {
    val reason = (this as? CommandResult.NotSent)?.reason as? NotSentReason.RouteNotValidNow
    val verdict = reason?.verdict as? RouteVerdict.Invalid ?: return toString()
    return "NotSent(RouteNotValidNow(${verdict.violations.joinToString { it::class.simpleName.orEmpty() }}))"
}
