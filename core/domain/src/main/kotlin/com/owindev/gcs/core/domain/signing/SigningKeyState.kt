package com.owindev.gcs.core.domain.signing

/** Where the link's signing key stands (REQ-065, ADR 0012). It never carries the key. */
enum class SigningKeyState {

    /** Not read from storage yet: nothing may be taken for "no key". */
    LOADING,

    NONE,

    /** Made, and not active until the vehicle signs with it. */
    WAITING,

    ACTIVE,

    /** The active key stays in use until the vehicle signs with the new one. */
    ACTIVE_NEW_WAITING,

    /** There is, or may be, a key, and it cannot be read. */
    UNREADABLE,

    UNREADABLE_NEW_WAITING,
}
