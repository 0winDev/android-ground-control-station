package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.mavlink.FrameSigner
import kotlinx.coroutines.flow.StateFlow

/** Signs what the link sends with the active key of [keys] (REQ-064, ADR 0012). */
internal class LinkSigning(private val keys: StateFlow<LinkKeys>, private val clock: SigningClock) {

    private var signer: Keyed? = null

    /** Before each frame's route and gates are read, so that the disk never comes between them and the socket. */
    suspend fun prepare() {
        if (keys.value.active is ActiveKey.Held) clock.prepare()
    }

    /**
     * What to send for the unsigned [frame], or `null` if it may not leave: the key is not read yet or cannot be read,
     * and it would go unsigned; with [signedOnly], not without a key either. From one caller at a time, in the order
     * the frames leave.
     */
    fun outgoing(frame: ByteArray, signedOnly: Boolean = false): ByteArray? = when (val active = keys.value.active) {
        ActiveKey.Loading, ActiveKey.Lost -> null

        ActiveKey.None -> frame.takeUnless { signedOnly }

        is ActiveKey.Held -> {
            val current = signer?.takeIf { it.key === active }
                ?: Keyed(active, FrameSigner(active.key, GCS_LINK_ID)).also { signer = it }
            clock.next()?.let { timestamp -> current.tool.sign(frame, timestamp) }
        }
    }

    /** A [tool] made for one [key]. */
    private class Keyed(val key: ActiveKey.Held, val tool: FrameSigner)

    companion object {
        /** Not one of QGroundControl's (0 to 15), which has the same system and component IDs (ADR 0012). */
        const val GCS_LINK_ID = 100
    }
}
