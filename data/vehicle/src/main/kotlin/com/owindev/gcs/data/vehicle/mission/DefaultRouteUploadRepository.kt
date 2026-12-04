package com.owindev.gcs.data.vehicle.mission

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1
import com.owindev.gcs.data.vehicle.command.UploadAdmission
import com.owindev.gcs.data.vehicle.command.keyedBy
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Uploads a route behind the sender's gates (REQ-057, ADR 0010): judged valid against the vehicle's home when asked,
 * then every message checked by [UploadGates] under the sender's lock. Each upload runs in the application [scope],
 * so cancelling its caller never stops it; a session end, LOST, a key change or the operator stop it as an
 * [UploadInput.Stop], and it always ends in one result, logged with the system ID only (MASVS-PRIVACY).
 */
// One collaborator per part of the upload: the judge, the gates, the link, the admission and the machine's runner.
@Suppress("LongParameterList")
@Singleton
internal class DefaultRouteUploadRepository @Inject constructor(
    private val keys: CommandKeys,
    private val vehicles: VehicleRepository,
    private val telemetry: TelemetryStore,
    private val validator: RouteValidator,
    private val gates: UploadGates,
    private val sender: GcsMessageSender,
    private val session: LinkSession,
    private val admission: UploadAdmission,
    private val runner: MissionUploadRunner,
    @param:ApplicationScope private val scope: CoroutineScope,
) : RouteUploadRepository {

    private val lock = Any()

    /** The running upload, published when it is admitted, before its job starts; guarded by [lock]. */
    private var running: Running? = null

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

    /** Judged, routed, planned and admitted now, or why not, in that order. */
    private fun admit(key: CommandKey, route: Route): Start {
        val verdict = validator.judge(route, key.systemId, telemetry.telemetry.value)
        val open = keys.keyedBy(key).routeTo(key.systemId)
        val upload = (verdict as? RouteVerdict.Valid)?.let { valid ->
            (open as? CommandRoute.Open)?.let { GatedUpload(key, route, valid.home.value, it.address) }
        }
        val plan = upload?.let(::missionPlanOf)
        return when {
            verdict !is RouteVerdict.Valid -> Start.Refused(UploadNotSentReason.NotValid(verdict))

            open is CommandRoute.Closed -> Start.Refused(UploadNotSentReason.Refused(open.reason))

            upload == null || plan == null -> Start.Refused(UploadNotSentReason.InvalidPlan)

            else -> admission.admitUpload()?.let { token ->
                Start.Admitted(Running(upload, plan, token).also { synchronized(lock) { running = it } })
            } ?: Start.Refused(UploadNotSentReason.Refused(NotSentReason.Busy))
        }
    }

    private suspend fun runAdmitted(upload: Running): UploadResult {
        var result: UploadResult? = null
        try {
            return run(upload).also { result = it }
        } finally {
            synchronized(lock) { if (running === upload) running = null }
            admission.uploadEnded(upload.token, clearUnanswered = result?.clear is MissionClear.NoAnswer)
            result?.let { report(upload.gated.key, it) }
        }
    }

    /**
     * Inputs are never closed: a stop the clear keeps waiting through must still let its MISSION_ACK arrive, and once
     * the session ends nothing of it does.
     */
    private suspend fun run(upload: Running): UploadResult = coroutineScope {
        val current = session.session.value
        val inputs = upload.inputs
        launch(start = CoroutineStart.UNDISPATCHED) {
            session.messages.collect { received ->
                if (received.belongsTo(upload.gated, current)) inputs.trySend(UploadInput.Received(received.message))
            }
        }
        stopsOn(upload.gated, current, inputs)
        val result = runner.run(upload.plan, send = { message -> send(message, upload) }, inputs)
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

    /**
     * Only the upload's own exchange: its vehicle's autopilot, by the address the upload started on while that route
     * stands, in this session, addressed to this GCS. Another GCS's requests or ACCEPTED on a shared link never count.
     */
    private fun ReceivedMessage.belongsTo(upload: GatedUpload, current: SessionId): Boolean {
        val target = when (val transfer = message) {
            is MissionRequest -> transfer.targetSystem to transfer.targetComponent
            is MissionRequestInt -> transfer.targetSystem to transfer.targetComponent
            is MissionAck -> transfer.targetSystem to transfer.targetComponent
            else -> return false
        }
        return session == current &&
            systemId == upload.key.systemId.value &&
            componentId == MAV_COMP_ID_AUTOPILOT1 &&
            sender == upload.address &&
            target == THIS_GCS &&
            (gates.clearRoute(upload) as? CommandRoute.Closed)?.reason != NotSentReason.RouteChanged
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
    private class Running(val gated: GatedUpload, val plan: MissionUploadPlan, val token: Any) {
        val inputs = Channel<UploadInput>(Channel.UNLIMITED)

        @Volatile
        var stopped = false

        /** Touched only by the upload's own runner. */
        var countsAsked = 0
    }

    private sealed interface Start {
        data class Admitted(val running: Running) : Start

        data class Refused(val reason: UploadNotSentReason) : Start
    }

    private companion object {
        const val TAG = "RouteUpload"
        val THIS_GCS = GcsMessageSender.GCS_SYSTEM_ID to GcsMessageSender.GCS_COMPONENT_ID
    }
}

private val UploadResult.clear: MissionClear?
    get() = when (this) {
        is UploadResult.Rejected -> clear
        is UploadResult.Failed -> clear
        is UploadResult.NoAnswer -> clear
        UploadResult.Accepted, is UploadResult.NotSent -> null
    }
