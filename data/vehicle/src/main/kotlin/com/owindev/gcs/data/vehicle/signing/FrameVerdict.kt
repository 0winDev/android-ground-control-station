package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.mavlink.SignatureResult

/** What the link does with a received frame, and why (REQ-066, ADR 0012). */
internal enum class FrameVerdict(val accepted: Boolean) {
    VERIFIED(accepted = true),

    /** Not signed, and no key is active. */
    NO_KEY_NEEDED(accepted = true),

    /** Signed, and no key is active to verify it with. */
    NOT_VERIFIED(accepted = true),

    UNSIGNED(accepted = false),
    BAD_SIGNATURE(accepted = false),
    REPLAYED(accepted = false),
    TOO_OLD(accepted = false),
    TOO_MANY_STREAMS(accepted = false),

    /** One of this GCS's own, sent back. */
    OWN(accepted = false),

    /** The key is not read yet or cannot be read. */
    KEY_UNAVAILABLE(accepted = false),
}

internal fun SignatureResult.toVerdict(): FrameVerdict = when (this) {
    SignatureResult.UNSIGNED -> FrameVerdict.UNSIGNED
    SignatureResult.BAD_SIGNATURE -> FrameVerdict.BAD_SIGNATURE
    SignatureResult.REPLAYED -> FrameVerdict.REPLAYED
    SignatureResult.TOO_MANY_STREAMS -> FrameVerdict.TOO_MANY_STREAMS
    SignatureResult.TOO_OLD -> FrameVerdict.TOO_OLD
    SignatureResult.VERIFIED -> FrameVerdict.VERIFIED
}
