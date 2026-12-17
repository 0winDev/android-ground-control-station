package com.owindev.gcs.core.domain.signing

import kotlinx.coroutines.flow.Flow

/**
 * What the operator is told about the live link's signatures (REQ-068). Signed proves who wrote a frame: it promises
 * neither secrecy nor that the link is safe.
 */
data class LinkSecurity(
    val status: LinkSecurityStatus,
    /** A key made in the app that the vehicle has not signed with yet. */
    val keyWaiting: Boolean = false,
    /** Why frames of the active vehicle, or of any vehicle while there is none, are being rejected. */
    val rejection: FrameRejection? = null,
    /** The vehicle has the key, but its signing clock is over a minute behind, and nothing of it verifies. */
    val clockBehind: Boolean = false,
) {

    companion object {
        /** For a replay, which is neither signed nor unsigned, and until the key is read. */
        val UNKNOWN: LinkSecurity = LinkSecurity(LinkSecurityStatus.UNKNOWN)
    }
}

/** Why frames are rejected, the one to show first when there are several. */
enum class FrameRejection {

    /** Made with another key, or altered. */
    BAD_SIGNATURE,

    UNSIGNED,

    /** Heard before, or too old. */
    REPEATED,

    TOO_MANY_STREAMS,
}

/** The live link's signatures as the app judges them. Implemented in `:data:vehicle` and bound there with Hilt. */
interface LinkSecurityRepository {

    /** Judged again by itself as time passes, for as long as it is collected; it never opens the link. */
    val security: Flow<LinkSecurity>
}
