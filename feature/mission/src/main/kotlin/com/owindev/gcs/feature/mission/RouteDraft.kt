package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.saved.WriteResult
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The route being edited (REQ-061), kept while the process lives: the editor closes on its own when a vehicle arms.
 * Nothing is saved until the operator asks. Used on the main thread alone: a save and an edit never overlap.
 */
@Singleton
class RouteDraft @Inject constructor(private val routes: SavedRouteRepository) : FlightRouteSource {

    /** Each route opened or started gets its own, so a save that ends late writes on the route it was asked for. */
    private val editing = MutableStateFlow(MutableStateFlow(MissionUiState()))

    /** The route in the editor now; another one after [open] or [startNew]. */
    internal val state: MutableStateFlow<MissionUiState> get() = editing.value

    /** [state] across the routes opened. */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val states: Flow<MissionUiState> = editing.flatMapLatest { it }

    override val flightRoute: Flow<FlightRoute>
        get() = states.map { FlightRoute(it.route, it.name) }.distinctUntilChanged()

    internal val savedRoutes: Flow<List<SavedRoute>> get() = routes.routes

    /** Storage calls run one at a time, in the order they were asked for. */
    private val writing = Mutex()

    /**
     * Saves the draft under [name] as it is now; an edit made meanwhile stays unsaved. Leaving the editor does not stop
     * it: a first save whose id was lost would be kept twice.
     */
    internal suspend fun save(name: RouteName) {
        val asked = state
        val route = asked.value.route
        withContext(NonCancellable) {
            writing.withLock {
                asked.update { it.copy(saveFailed = false) }
                val id = write(asked.value.saved?.id, name, route)
                asked.update {
                    if (id == null) it.copy(saveFailed = true) else it.copy(saved = SavedRoute(id, name, route))
                }
            }
        }
    }

    /** Puts a new route in the editor, dropping the one there. */
    internal fun startNew() {
        edit(MissionUiState())
    }

    /**
     * Puts the route kept as [id] in the editor, dropping the one there; false, and nothing changes, if it cannot be
     * read. It is read after the saves already asked for: one may be writing this same route.
     */
    internal suspend fun open(id: RouteId): Boolean = writing.withLock {
        val kept = routes.routes.firstOrNull()?.find { it.id == id } ?: return false
        edit(MissionUiState(route = kept.route, name = kept.name, saved = kept))
        true
    }

    /**
     * Deletes the route kept as [id]; false if the storage failed. The one in the editor stays there, unsaved. Leaving
     * the editor does not stop it: the draft would go on as saved.
     */
    internal suspend fun delete(id: RouteId): Boolean = withContext(NonCancellable) {
        writing.withLock {
            val deleted = routes.delete(id) != WriteResult.StorageFailed
            if (deleted) state.update { if (it.saved?.id == id) it.copy(saved = null) else it }
            deleted
        }
    }

    private fun edit(another: MissionUiState) {
        editing.value = MutableStateFlow(another.copy(session = state.value.session + 1))
    }

    /** The id the route is kept as, or `null` if the storage failed. One deleted meanwhile is saved as new. */
    private suspend fun write(id: RouteId?, name: RouteName, route: Route): RouteId? =
        when (id?.let { routes.replace(it, name, route) }) {
            WriteResult.Done -> id
            WriteResult.StorageFailed -> null
            WriteResult.NotFound, null -> (routes.save(name, route) as? SaveResult.Saved)?.id
        }
}
