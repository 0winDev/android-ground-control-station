package com.owindev.gcs.core.domain.signing

import kotlinx.coroutines.flow.StateFlow

/**
 * Whether a mission transfer with the vehicle runs (REQ-057, REQ-058), so that no key action starts meanwhile
 * (REQ-067): an upload from its admission to its end, its stop and clear included, the window in which a clear's late
 * answer may still come, or a read-back downloading.
 */
interface MissionTransferRepository {

    val running: StateFlow<Boolean>
}
