package com.owindev.gcs.data.vehicle.command

import kotlinx.coroutines.flow.StateFlow

/**
 * Key actions never overlap a route upload (#228), nor an arm, take off or route start (#242): decided under the
 * command service's lock.
 */
internal interface KeyActionAdmission {

    /** An upload holds the admission, or its clear left without answer and the vehicle may still be receiving. */
    val uploading: StateFlow<Boolean>

    /** An arm, take off or route start waits for its answer or is within its late window. */
    val commanding: StateFlow<Boolean>

    /**
     * A token for a key action, or `null` while [uploading], [commanding] or another one runs; no upload, arm, take off
     * or route start starts until it ends.
     */
    fun admitKeyAction(): Any?

    fun keyActionEnded(token: Any)
}
