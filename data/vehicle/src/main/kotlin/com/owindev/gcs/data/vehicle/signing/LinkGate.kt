package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.MavlinkFrame
import com.owindev.gcs.core.mavlink.RawFrame
import com.owindev.gcs.core.mavlink.SignatureResult
import com.owindev.gcs.core.mavlink.SignatureVerifier
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import java.net.InetSocketAddress
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Decides what the live link takes, by the keys as ADR 0012's table says (REQ-066), and learns the vehicle's signing
 * time from what verifies (REQ-064).
 *
 * The first valid signature of the active vehicle's autopilot made with the waiting key, whatever its time, has
 * [activate] make it the active one (REQ-067); with no active vehicle yet, the first autopilot that signs with it is
 * pinned. It runs in [scope], so no frame waits for the disk, and again after [STORE_RETRY] while it is not stored.
 */
// One parameter per collaborator; grouping them would only hide that.
@Suppress("LongParameterList")
internal class LinkGate(
    private val keys: StateFlow<LinkKeys>,
    private val clock: SigningClock,
    private val activeVehicle: ActiveVehicle,
    private val tally: FrameTally,
    private val times: FrameTimes,
    private val scope: CoroutineScope,
    private val activate: suspend (proved: ByteArray) -> KeyChangeResult,
) {

    // Only the receive loop touches these. One verifier for as long as its key is used, waiting or active, or it would
    // take frames again that it had already heard.
    private var activeVerifier: Keyed? = null
    private var waitingVerifier: Keyed? = null
    private var provedKey: ByteArray? = null
    private var timedUnder: ActiveKey? = null
    private val otherSigners = mutableSetOf<SystemId>()

    // No buffer: an address is answered while its frame is recent, or not at all.
    private val lagging = Channel<VehicleTarget>(Channel.RENDEZVOUS)

    /** Changes when what the link accepts does: what was accepted before must not outlive it. */
    val activeKey: Flow<ActiveKey> = keys.map { it.active }.distinctUntilChanged()

    /** Until the key has been read: before that nothing is accepted, and what is asked for only once would be lost. */
    suspend fun awaitRead() {
        keys.first { it.active != ActiveKey.Loading }
        clock.load()
    }

    /**
     * The next vehicle whose frame has a valid signature made with the active key but is too old: its signing clock is
     * behind, and stays so until it hears a signed frame. One that comes while nobody waits here is forgotten.
     */
    suspend fun nextLagging(): VehicleTarget = lagging.receive()

    /** From the receive loop only, and for the live link's frames only. */
    fun received(raw: RawFrame, sender: InetSocketAddress, session: SessionId): FrameVerdict {
        val current = keys.value
        val frame = (raw as? RawFrame.Valid)?.frame
        val verdict = verdictOn(raw, frame, current, session)
        if (verdict == FrameVerdict.TOO_OLD && current.active is ActiveKey.Held && frame.isFromVehicle()) {
            lagging.trySend(VehicleTarget(SystemId(frame.systemId), sender))
        }
        tally.count(verdict, frame?.systemId ?: FrameTally.UNKNOWN_SYSTEM)
        if (current.active != timedUnder) times.clear()
        timedUnder = current.active
        if (frame != null) times.arrived(verdict, frame.systemId, fromAutopilot = frame.isFromVehicle())
        return verdict
    }

    private fun verdictOn(raw: RawFrame, frame: MavlinkFrame?, current: LinkKeys, session: SessionId): FrameVerdict {
        val withWaiting = current.waiting?.let { key ->
            val result = waitingVerifierOf(key).verify(raw, clock.now())
            if (result in VALID_SIGNATURES && frame.isFromVehicle()) proved(key, SystemId(frame.systemId), session)
            result.toVerdict()
        }
        return when (val active = current.active) {
            ActiveKey.Loading -> FrameVerdict.KEY_UNAVAILABLE

            ActiveKey.None ->
                if (frame?.signature == null) FrameVerdict.NO_KEY_NEEDED else FrameVerdict.NOT_VERIFIED

            is ActiveKey.Held -> if (frame.isOwn()) FrameVerdict.OWN else verifyActive(active.key, raw)

            ActiveKey.Lost -> withWaiting ?: FrameVerdict.KEY_UNAVAILABLE
        }
    }

    private fun verifyActive(key: ByteArray, raw: RawFrame): FrameVerdict {
        val current = activeVerifier?.takeIf { it.key.contentEquals(key) }
            ?: (waitingVerifier?.takeIf { it.key.contentEquals(key) }?.tool ?: SignatureVerifier(key))
                .let { Keyed(key, it) }
                .also { activeVerifier = it }
        val result = current.tool.verify(raw, clock.now())
        clock.heard(current.tool.highestTimestamp)
        return result.toVerdict()
    }

    private fun waitingVerifierOf(key: ByteArray): SignatureVerifier {
        val current = waitingVerifier?.takeIf { it.key.contentEquals(key) } ?: Keyed(key, SignatureVerifier(key)).also {
            waitingVerifier = it
            otherSigners.clear()
        }
        return current.tool
    }

    /** [systemId] signed with the [waiting] key: told to [activate] once per key, if it is the active vehicle. */
    private fun proved(waiting: ByteArray, systemId: SystemId, session: SessionId) {
        activeVehicle.pinFirst(systemId, session)
        if (activeVehicle.liveSystemId != systemId) {
            val isNew = otherSigners.add(systemId)
            if (isNew) Log.w(TAG, "System ${systemId.value}, not the active one, signs with the new key")
        } else if (provedKey !== waiting) {
            provedKey = waiting
            scope.launch {
                while (activate(waiting) == KeyChangeResult.STORAGE_FAILED) delay(STORE_RETRY)
            }
        }
    }

    /** A [tool] made for one [key]. */
    private class Keyed(val key: ByteArray, val tool: SignatureVerifier)

    companion object {
        val STORE_RETRY: Duration = 30.seconds

        private val VALID_SIGNATURES = setOf(
            SignatureResult.VERIFIED,
            SignatureResult.REPLAYED,
            SignatureResult.TOO_OLD,
            SignatureResult.TOO_MANY_STREAMS,
        )
        private const val TAG = "LinkGate"
    }
}

/** From an autopilot, and not one that takes a ground station's system ID or the broadcast one. */
@OptIn(ExperimentalContracts::class)
private fun MavlinkFrame?.isFromVehicle(): Boolean {
    contract { returns(true) implies (this@isFromVehicle != null) }
    return this != null && componentId == MAV_COMP_ID_AUTOPILOT1 && systemId in 1 until GcsMessageSender.GCS_SYSTEM_ID
}

/** Sent back by a relay: the link ID tells this GCS from QGroundControl, which has its other two IDs. */
private fun MavlinkFrame?.isOwn(): Boolean = this != null &&
    systemId == GcsMessageSender.GCS_SYSTEM_ID &&
    componentId == GcsMessageSender.GCS_COMPONENT_ID &&
    signature?.first() == LinkSigning.GCS_LINK_ID.toByte()
