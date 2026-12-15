package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.vehicle.command.CommandKey

/** An upload admitted for [key], with the [route] it was confirmed with, whatever the editor holds now (REQ-057). */
sealed interface UploadState {

    val key: CommandKey
    val route: Route

    /** [earlier] are the uploads whose warning still holds meanwhile; its result can end only its own vehicle's. */
    data class Running(
        override val key: CommandKey,
        override val route: Route,
        val progress: UploadProgress,
        val earlier: List<Ended> = emptyList(),
    ) : UploadState

    /**
     * Kept until the next upload is admitted or, with nothing [unresolved], the operator dismisses it. [earlier] are
     * the uploads before it that may have left an unknown mission and that it did not resolve, one per vehicle: their
     * warning still holds.
     */
    data class Ended(
        override val key: CommandKey,
        override val route: Route,
        val result: UploadResult,
        val earlier: List<Ended> = emptyList(),
    ) : UploadState
}

/** The ended uploads that may have left an unknown mission on a vehicle, this one included, whose warning stands. */
val UploadState.unresolved: List<UploadState.Ended>
    get() = when (this) {
        is UploadState.Running -> earlier

        is UploadState.Ended ->
            listOfNotNull(copy(earlier = emptyList()).takeIf { result.leavesUnknownMission }) + earlier
    }

/** Those that still stand once an upload to [key] ended in [result]: it speaks only for its own vehicle. */
fun List<UploadState.Ended>.stillUnresolvedAfter(key: CommandKey, result: UploadResult): List<UploadState.Ended> =
    filter { it.key.systemId != key.systemId || result.changedNothing }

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
