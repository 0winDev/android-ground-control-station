package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.saved.WriteResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The route being edited (REQ-061), kept while the process lives: the editor closes on its own when a vehicle arms.
 * Nothing is saved until the operator asks. Used on the main thread alone: a save and an edit never overlap.
 */
@Singleton
class RouteDraft @Inject constructor(private val routes: SavedRouteRepository) {

    internal val state = MutableStateFlow(MissionUiState())

    private val writing = Mutex()

    /**
     * Saves the draft under [name] as it is now; an edit made meanwhile stays unsaved. Leaving the editor does not stop
     * it: a first save whose id was lost would be kept twice.
     */
    internal suspend fun save(name: RouteName) {
        val route = state.value.route
        withContext(NonCancellable) {
            writing.withLock {
                state.update { it.copy(saveFailed = false) }
                val id = write(state.value.saved?.id, name, route)
                state.update {
                    if (id == null) it.copy(saveFailed = true) else it.copy(saved = SavedRoute(id, name, route))
                }
            }
        }
    }

    /** The id the route is kept as, or `null` if the storage failed. One deleted meanwhile is saved as new. */
    private suspend fun write(id: RouteId?, name: RouteName, route: Route): RouteId? =
        when (id?.let { routes.replace(it, name, route) }) {
            WriteResult.Done -> id
            WriteResult.StorageFailed -> null
            WriteResult.NotFound, null -> (routes.save(name, route) as? SaveResult.Saved)?.id
        }
}
