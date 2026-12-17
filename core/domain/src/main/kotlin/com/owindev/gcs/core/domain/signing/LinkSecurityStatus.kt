package com.owindev.gcs.core.domain.signing

import kotlinx.coroutines.flow.Flow

/**
 * Whether the live link is signed (REQ-068). Signed proves who wrote a frame: it promises neither secrecy nor that the
 * link is safe.
 */
enum class LinkSecurityStatus {

    /** In a replay, which is neither signed nor unsigned, and until the key is read. */
    UNKNOWN,

    UNSIGNED,

    /** The vehicle signs, and this app has no active key to verify it with. */
    SIGNED_NOT_VERIFIED,

    /** Only while frames of the vehicle's autopilot keep verifying. */
    SIGNED,

    /** There is an active key, and nothing recent of the vehicle verifies with it. */
    NOTHING_VERIFIED,

    KEY_UNREADABLE,
}

/** The live link's signatures as the app judges them. Implemented in `:data:vehicle` and bound there with Hilt. */
interface LinkSecurityRepository {

    /** Judged again by itself as time passes, for as long as it is collected; it never opens the link. */
    val status: Flow<LinkSecurityStatus>
}
