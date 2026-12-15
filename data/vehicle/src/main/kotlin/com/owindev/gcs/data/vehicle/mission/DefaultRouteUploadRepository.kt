package com.owindev.gcs.data.vehicle.mission

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.stillUnresolvedAfter
import com.owindev.gcs.core.domain.route.upload.unresolved
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.command.UploadAdmission
import com.owindev.gcs.data.vehicle.command.keyedBy
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.mission.MissionUploadMachine.State
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Uploads a route behind the sender's gates (REQ-057, ADR 0010): judged valid against the vehicle's home when asked,
 * then every message checked by [UploadGates] under the sender's lock. Each upload runs in the application [scope],
 * so cancelling its caller never stops it; a session end, LOST, a key change or the operator stop it as an
 * [UploadInput.Stop], and it always ends in one result, logged with the system ID only (MASVS-PRIVACY). The mission
 * read-back is told when an upload is admitted and when it ends (REQ-058).
 */
// One collaborator per part of the upload: the judge, the gates, the link, the admission, the read and the runner.
@Suppress("LongParameterList")
@Singleton
internal class DefaultRouteUploadRepository @Inject constructor(
    private val keys: CommandKeys,
    private val vehicles: VehicleRepository,
    private val preparer: UploadPreparer,
    private val gates: UploadGates,
    private val sender: GcsMessageSender,
    private val session: LinkSession,
    private val admission: UploadAdmission,
    private val reads: MissionReads,
    private val runner: MissionUploadRunner,
    @param:ApplicationScope private val scope: CoroutineScope,
) : RouteUploadRepository {

    private val lock = Any()

    /** The running upload, published when it is admitted, before its job starts; guarded by [lock]. */
    private var running: Running? = null

    /** Written only between an upload's admission and its release, one upload at a time, and by [dismiss]. */
    private val mutableState = MutableStateFlow<UploadState?>(null)

    override val state: StateFlow<UploadState?> = mutableState.asStateFlow()

    override fun refusalNow(key: CommandKey, route: Route): UploadNotSentReason? =
        when (val prepared = preparer.prepare(key, route)) {
            is PreparedUpload.Refused -> prepared.reason

            is PreparedUpload.Ready ->
                if (admission.admitsUpload()) {
                    (gates.countRoute(prepared.upload) as? CommandRoute.Closed)
                        ?.let { UploadNotSentReason.Refused(it.reason) }
                } else {
                    UploadNotSentReason.Refused(NotSentReason.Busy)
                }
        }

    override suspend fun upload(key: CommandKey, route: Route): UploadResult = when (val start = admit(key, route)) {
        is Start.Refused -> UploadResult.NotSent(start.reason).also { report(key, it) }

        // In the application scope, so the admission is released and the result logged even if the caller is gone.
        is Start.Admitted -> scope.async { runAdmitted(start.running) }.await()
    }

    /** No count or item leaves after it, a stop already queued included; a clear the upload needs still does. */
    override fun stop() {
        synchronized(lock) { running }?.let { upload ->
            upload.stopped = true
            upload.inputs.trySend(UploadInput.Stop(NotSentReason.StoppedByOperator))
        }
    }

    override fun dismiss(ended: UploadState.Ended) {
        if (ended.unresolved.isEmpty()) mutableState.compareAndSet(ended, null)
    }

    private fun admit(key: CommandKey, route: Route): Start = when (val prepared = preparer.prepare(key, route)) {
        is PreparedUpload.Refused -> Start.Refused(prepared.reason)

        is PreparedUpload.Ready -> admission.admitUpload()?.let { token ->
            val readWait = reads.uploadStarted()
            val unresolved = mutableState.value?.unresolved.orEmpty()
            val upload = Running(prepared.upload, prepared.plan, token, readWait, unresolved)
            // Before the state is published: an operator who sees the upload running can already stop it.
            synchronized(lock) { running = upload }
            mutableState.value = UploadState.Running(key, route, UploadProgress.Starting, unresolved)
            Start.Admitted(upload)
        } ?: Start.Refused(UploadNotSentReason.Refused(NotSentReason.Busy))
    }

    private suspend fun runAdmitted(upload: Running): UploadResult {
        var result: UploadResult? = null
        try {
            return run(upload).also { result = it }
        } finally {
            synchronized(lock) { if (running === upload) running = null }
            // Before the admission is released: the next upload's state must never be overwritten by this one's.
            mutableState.value = upload.endedWith(result)
            admission.uploadEnded(upload.token, clearUnanswered = result?.clear is MissionClear.NoAnswer)
            reads.uploadEnded()
            result?.let { report(upload.gated.key, it) }
        }
    }

    /**
     * Inputs are never closed: a stop the clear keeps waiting through must still let its MISSION_ACK arrive, and once
     * the session ends nothing of it does. It first waits for any answer to a read's request to have come, before it
     * listens: a late MISSION_ACK to the read names no request and would reject the upload. The gates are read after
     * the wait, and its session before it, so a session change during the wait stops it.
     */
    private suspend fun run(upload: Running): UploadResult = coroutineScope {
        val current = session.session.value
        delay(upload.readWait)
        val inputs = upload.inputs
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.messages.collect { received ->
                val gated = upload.gated
                if (received.isTransferOf(gated.key.systemId, gated.address, current, keys.keyedBy(gated.key))) {
                    inputs.trySend(UploadInput.Received(received.message))
                }
            }
        }
        stopsOn(upload.gated, current, inputs)
        val result = runner.run(
            plan = upload.plan,
            send = { message -> send(message, upload) },
            inputs = inputs,
            onState = { state -> mutableState.value = upload.runningIn(state) },
        )
        coroutineContext.cancelChildren()
        result
    }

    private fun CoroutineScope.stopsOn(upload: GatedUpload, current: SessionId, inputs: Channel<UploadInput>) {
        launch(start = CoroutineStart.UNDISPATCHED) {
            val next = session.session.first { it != current }
            val reason = if (next.origin == DataOrigin.REPLAY) NotSentReason.Replay else NotSentReason.LinkLost
            inputs.trySend(UploadInput.Stop(reason))
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            vehicles.vehicles.first { it[upload.key.systemId]?.link == VehicleLink.LOST }
            inputs.trySend(UploadInput.Stop(NotSentReason.LinkLost))
        }
        launch(start = CoroutineStart.UNDISPATCHED) {
            keys.commandKey.first { it != upload.key }
            inputs.trySend(UploadInput.Stop(NotSentReason.KeyChanged))
        }
    }

    /**
     * Only the first count needs the landed state and the full judgement: once it may have reached the vehicle,
     * ArduCopter slows both streams, so a count sent again passes the items' gates. A stop is read under the sender's
     * lock, so no count or item leaves after it.
     */
    private suspend fun send(message: MavlinkMessage, upload: Running): UploadSend {
        val firstCount = message is MissionCount && upload.countsAsked++ == 0
        val gated = upload.gated
        val sent = sender.sendMission(message) {
            when {
                message is MissionClearAll -> gates.clearRoute(gated)
                upload.stopped -> CommandRoute.Closed(NotSentReason.StoppedByOperator)
                firstCount -> gates.countRoute(gated)
                else -> gates.itemRoute(gated)
            }
        }
        return when (sent) {
            CommandSendResult.Sent -> UploadSend.Sent
            is CommandSendResult.NotSent -> UploadSend.Refused(sent.reason)
        }
    }

    /** The result's kind and why, never a verdict's home: a position stays out of the log. */
    private fun report(key: CommandKey, result: UploadResult) {
        val why = when (result) {
            is UploadResult.NotSent ->
                (result.reason as? UploadNotSentReason.Refused)?.reason?.toString() ?: result.reason::class.simpleName

            is UploadResult.NoAnswer -> result.stoppedBy?.toString()

            is UploadResult.Rejected -> result.result.name

            is UploadResult.Failed, UploadResult.Accepted -> null
        }
        val line = listOfNotNull(
            "Upload to system ${key.systemId.value}: ${result::class.simpleName}",
            why,
            result.clear?.let { "clear $it" },
        ).joinToString(" ")
        if (result == UploadResult.Accepted) Log.i(TAG, line) else Log.w(TAG, line)
    }

    /** One admitted upload: what was confirmed, its plan, its admission and its inputs. */
    private class Running(
        val gated: GatedUpload,
        val plan: MissionUploadPlan,
        val token: Any,
        val readWait: Duration,
        val unresolved: List<UploadState.Ended>,
    ) {
        val inputs = Channel<UploadInput>(Channel.UNLIMITED)

        @Volatile
        var stopped = false

        /** Touched only by the upload's own runner. */
        var countsAsked = 0

        fun runningIn(state: State) = UploadState.Running(
            key = gated.key,
            route = gated.route,
            progress = state.progress(gated.route.items.size),
            earlier = unresolved,
        )

        /** One that broke has no result to show, but still shows those it did not resolve. */
        fun endedWith(result: UploadResult?): UploadState.Ended? = if (result == null) {
            unresolved.firstOrNull()?.copy(earlier = unresolved.drop(1))
        } else {
            UploadState.Ended(gated.key, gated.route, result, unresolved.stillUnresolvedAfter(gated.key, result))
        }
    }

    private sealed interface Start {
        data class Admitted(val running: Running) : Start

        data class Refused(val reason: UploadNotSentReason) : Start
    }

    private companion object {
        const val TAG = "RouteUpload"
    }
}

private val UploadResult.clear: MissionClear?
    get() = when (this) {
        is UploadResult.Rejected -> clear
        is UploadResult.Failed -> clear
        is UploadResult.NoAnswer -> clear
        UploadResult.Accepted, is UploadResult.NotSent -> null
    }

/** Seq 0 is home, so a later seq is the route's item counted from 1; the highest one asked for never goes back. */
private fun State.progress(routeItems: Int): UploadProgress = when (this) {
    is State.SendingCount -> UploadProgress.Starting
    is State.Transferring -> if (highest == 0) UploadProgress.Starting else UploadProgress.Item(highest, routeItems)
    is State.Clearing -> UploadProgress.Clearing
    is State.Outwaiting, is State.Ended -> UploadProgress.Stopping
}
