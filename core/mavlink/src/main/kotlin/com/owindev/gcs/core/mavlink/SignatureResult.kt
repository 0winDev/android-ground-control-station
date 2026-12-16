package com.owindev.gcs.core.mavlink

/** What [SignatureVerifier] finds in a frame, in the order it checks. */
enum class SignatureResult {
    UNSIGNED,

    /** Made with another key, or changed on the way. */
    BAD_SIGNATURE,

    /** A valid signature, but not newer than the last one verified from the same system, component and link ID. */
    REPLAYED,

    /** A valid signature from a new stream when the table of streams is full. */
    TOO_MANY_STREAMS,

    /** A valid signature from a new stream more than one minute behind: the sender's clock is behind (ADR 0012). */
    TOO_OLD,

    VERIFIED,
}
