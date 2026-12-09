package com.owindev.gcs.core.domain.route.saved

import com.owindev.gcs.core.domain.route.Route
import kotlinx.coroutines.flow.Flow

/** The routes kept on the device (REQ-059). No storage failure reaches the caller as an exception. */
interface SavedRouteRepository {

    /**
     * Every route that can be read whole, by id, again after each change; a route that cannot is left out, never cut
     * short. Completes when the storage fails.
     */
    val routes: Flow<List<SavedRoute>>

    /** Keeps [route] under [name] as a new route. */
    suspend fun save(name: RouteName, route: Route): SaveResult

    /** Replaces the name and the whole route kept as [id]. */
    suspend fun replace(id: RouteId, name: RouteName, route: Route): WriteResult

    /** Deletes the route kept as [id]. */
    suspend fun delete(id: RouteId): WriteResult
}

/** How a [SavedRouteRepository.save] ended. */
sealed interface SaveResult {

    data class Saved(val id: RouteId) : SaveResult

    /** The storage refused the write; nothing was kept. */
    data object StorageFailed : SaveResult
}

/** How a change to a kept route ended. */
sealed interface WriteResult {

    data object Done : WriteResult

    /** No route is kept as that id; nothing was changed. */
    data object NotFound : WriteResult

    /** The storage refused the write; the route is as it was. */
    data object StorageFailed : WriteResult
}
