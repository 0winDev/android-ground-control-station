package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.mavlink.FrameSigner
import com.owindev.gcs.core.mavlink.RawFrame
import com.owindev.gcs.core.mavlink.SignatureVerifier
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/**
 * Signs what the link sends with the active key of [keys] (REQ-064, ADR 0012), and learns the vehicle's signing time
 * from what it hears. Nothing received is rejected yet (#211).
 */
internal class LinkSigning(private val keys: StateFlow<LinkKeys>, private val clock: SigningClock) {

    private var signer: Keyed<FrameSigner>? = null
    private var verifier: Keyed<SignatureVerifier>? = null

    /** Until the key has been read: before that nothing is accepted, and what is asked for only once would be lost. */
    suspend fun awaitRead() {
        if (keys.first { it.active != ActiveKey.Loading }.active is ActiveKey.Held) clock.load()
    }

    /** Before each frame's route and gates are read, so that the disk never comes between them and the socket. */
    suspend fun prepare() {
        if (keys.value.active is ActiveKey.Held) clock.prepare()
    }

    /**
     * What to send for the unsigned [frame], or `null` if it may not leave: the key is not read yet or cannot be read,
     * and it would go unsigned. From one caller at a time, in the order the frames leave.
     */
    fun outgoing(frame: ByteArray): ByteArray? = when (val active = keys.value.active) {
        ActiveKey.Loading, ActiveKey.Lost -> null

        ActiveKey.None -> frame

        is ActiveKey.Held -> {
            val current = signer?.takeIf { it.key === active }
                ?: Keyed(active, FrameSigner(active.key, GCS_LINK_ID)).also { signer = it }
            clock.next()?.let { timestamp -> current.tool.sign(frame, timestamp) }
        }
    }

    /**
     * Takes the time of a [frame] that verifies: after a reboot the vehicle's clock is ahead of the real time, and it
     * would ignore this GCS. From the receive loop only.
     */
    fun received(frame: RawFrame) {
        val active = keys.value.active as? ActiveKey.Held ?: return
        // One for as long as the key is used, or it would take frames again that it had already heard.
        val current = verifier?.takeIf { it.key === active }
            ?: Keyed(active, SignatureVerifier(active.key)).also { verifier = it }
        current.tool.verify(frame, clock.now())
        clock.heard(current.tool.highestTimestamp)
    }

    /** A [tool] made for one [key]. */
    private class Keyed<T>(val key: ActiveKey.Held, val tool: T)

    companion object {
        /** Not one of QGroundControl's (0 to 15), which has the same system and component IDs (ADR 0012). */
        const val GCS_LINK_ID = 100
    }
}
