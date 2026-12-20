package com.owindev.gcs.data.vehicle.command

import kotlinx.coroutines.flow.StateFlow

/** Key actions and route uploads never overlap (REQ-067, #228), decided under the command service's lock. */
internal interface KeyActionAdmission {

    /** An upload holds the admission, or its clear left without answer and the vehicle may still be receiving. */
    val uploading: StateFlow<Boolean>

    /** A token for a key action, or `null` while [uploading] or another one runs; no upload starts until it ends. */
    fun admitKeyAction(): Any?

    fun keyActionEnded(token: Any)
}
