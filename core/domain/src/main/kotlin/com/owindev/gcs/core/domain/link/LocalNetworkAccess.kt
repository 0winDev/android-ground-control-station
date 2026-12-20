package com.owindev.gcs.core.domain.link

import kotlinx.coroutines.flow.StateFlow

/**
 * Whether Android lets this app reach the local network the vehicle is on (`ACCESS_LOCAL_NETWORK`, Android 17+).
 * Without it the link's socket opens but receives nothing, so the link waits for it. Implemented in `:data:vehicle`.
 */
interface LocalNetworkAccess {

    /** Always true below Android 17; read again only by [refresh]. */
    val granted: StateFlow<Boolean>

    /** Whether the app's explanation was shown since the app started, so it is offered once. */
    val explained: Boolean

    /** Whether the system's dialog was asked for since the app started. */
    val requested: Boolean

    /** Reads the permission again: after the system's dialog, or on coming back from the app's settings. */
    fun refresh()

    fun markExplained()

    fun markRequested()
}
