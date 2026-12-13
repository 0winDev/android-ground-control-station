package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.vehicle.command.CommandKey

/** An upload admitted for [key], with the [route] it was confirmed with, whatever the editor holds now (REQ-057). */
sealed interface UploadState {

    val key: CommandKey
    val route: Route

    data class Running(override val key: CommandKey, override val route: Route, val progress: UploadProgress) :
        UploadState

    /** Kept until the next upload is admitted or the operator dismisses it. */
    data class Ended(override val key: CommandKey, override val route: Route, val result: UploadResult) : UploadState
}

/** Where a running upload is. */
sealed interface UploadProgress {

    /** The vehicle has not asked for the route's first item yet. */
    data object Starting : UploadProgress

    /** The vehicle asked for the route's item [number] of [count], from 1 and without home. */
    data class Item(val number: Int, val count: Int) : UploadProgress

    /** It failed, and the vehicle may still be receiving: the result waits until it has given up. */
    data object Stopping : UploadProgress

    /** It failed, and what it may have left on the vehicle is being cleared. */
    data object Clearing : UploadProgress
}
