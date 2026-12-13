package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.saved.SavedRoute
import java.text.Collator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The list of saved routes while it is open: [routes] by name, `null` until read; [unreadable] once the storage failed
 * to give them; [asking] is what waits for the operator's yes; [problem] is why the last action did nothing.
 */
internal data class SavedRoutesState(
    val routes: List<SavedRoute>? = null,
    val unreadable: Boolean = false,
    val asking: RouteAction? = null,
    val problem: RouteProblem? = null,
)

internal sealed interface RouteAction {

    data object New : RouteAction

    data class Open(val route: SavedRoute) : RouteAction

    data class Delete(val route: SavedRoute) : RouteAction
}

internal enum class RouteProblem { NOT_OPENED, NOT_DELETED }

/**
 * Opens, starts and deletes routes in the [draft]. [unapplied] says something typed waits: it counts as a change that
 * would be lost. [onReplaced] drops it once another route is in the editor.
 */
internal class SavedRoutesEditor(
    private val draft: RouteDraft,
    private val scope: CoroutineScope,
    private val unapplied: () -> Boolean,
    private val onReplaced: () -> Unit,
) {

    private val shown = MutableStateFlow<SavedRoutesState?>(null)

    /** `null` while the list is closed. */
    val state: StateFlow<SavedRoutesState?> = shown.asStateFlow()

    private var reading: Job? = null
    private var opening: Job? = null
    private var uncovering: Job? = null

    /**
     * Whether the list covers the editor, or did until a moment ago: a touch then is not meant for the route, such as
     * the second tap of a double tap that closed the list.
     */
    var covers = false
        private set

    fun onShow() {
        if (shown.value != null) return
        shown.value = SavedRoutesState()
        uncovering?.cancel()
        covers = true
        reading = scope.launch {
            draft.savedRoutes.collect { routes ->
                val byName = routes.sortedWith(compareBy(Collator.getInstance()) { it.name.text })
                shown.update { it?.copy(routes = byName) }
            }
            // The routes end only when the storage fails.
            shown.update { it?.copy(unreadable = true) }
        }
    }

    /** Closes the list; a route still being opened stays out of the editor. */
    fun onClose() {
        if (shown.value == null) return
        reading?.cancel()
        opening?.cancel()
        shown.value = null
        uncovering = scope.launch {
            delay(DOUBLE_TAP_MILLIS)
            covers = false
        }
    }

    /** Does [action] instead of one still being opened, asking first when it loses something: always for a delete, else only with unsaved changes. */
    fun onAction(action: RouteAction) {
        if (shown.value == null) return
        opening?.cancel()
        val loses = action is RouteAction.Delete || draft.state.value.unsaved || unapplied()
        if (loses) shown.update { it?.copy(asking = action, problem = null) } else perform(action)
    }

    fun onConfirm() {
        val action = shown.value?.asking ?: return
        shown.update { it?.copy(asking = null) }
        perform(action)
    }

    fun onCancel() = shown.update { it?.copy(asking = null) }

    private fun perform(action: RouteAction) {
        shown.update { it?.copy(problem = null) }
        when (action) {
            RouteAction.New -> {
                draft.startNew()
                replaced()
            }

            is RouteAction.Open -> opening = scope.launch {
                if (draft.open(action.route.id)) replaced() else say(RouteProblem.NOT_OPENED)
            }

            is RouteAction.Delete -> scope.launch {
                if (!draft.delete(action.route.id)) say(RouteProblem.NOT_DELETED)
            }
        }
    }

    private fun replaced() {
        onReplaced()
        onClose()
    }

    private fun say(problem: RouteProblem) = shown.update { it?.copy(problem = problem) }
}

/** Longer than the system's double tap, 300 ms. */
internal const val DOUBLE_TAP_MILLIS = 500L
