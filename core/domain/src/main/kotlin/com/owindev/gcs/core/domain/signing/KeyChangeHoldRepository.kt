package com.owindev.gcs.core.domain.signing

import kotlinx.coroutines.flow.StateFlow

/** What holds key actions off now (REQ-067), `null` if nothing: what to offer, never what is allowed. */
interface KeyChangeHoldRepository {

    val hold: StateFlow<KeyChangeHold?>
}

enum class KeyChangeHold {

    /**
     * A mission transfer with the vehicle (REQ-057, REQ-058): an upload, its stop and clear included, the 8 s after a
     * clear without answer, or a read-back downloading.
     */
    TRANSFER,

    /** An arm, take off or route start waiting for its answer or within its late window (REQ-042, REQ-044, REQ-060). */
    COMMAND,
}
