package com.owindev.gcs.core.domain.cot

import kotlinx.coroutines.flow.StateFlow

/** What the operator set for the Cursor on Target output (REQ-071); nothing is sent without a [destination]. */
data class CotSettings(
    val enabled: Boolean = false,
    val destination: CotDestination? = null,
    val callsign: CotCallsign = CotCallsign.DEFAULT,
) {

    /** Where to send now, `null` while the output is off. */
    val activeDestination: CotDestination? get() = destination.takeIf { enabled }
}

/** Keeps [CotSettings] across restarts, out of backups. Implemented in `:data:cot` and bound there with Hilt. */
interface CotSettingsRepository {

    val settings: StateFlow<CotSettings>

    /**
     * Applies [settings] at once and returns whether they were kept: `false` means a restart brings the previous ones
     * back, an output just turned off included.
     */
    suspend fun save(settings: CotSettings): Boolean
}
