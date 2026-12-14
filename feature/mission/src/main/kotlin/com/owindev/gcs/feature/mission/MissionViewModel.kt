package com.owindev.gcs.feature.mission

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.route.RouteEdit
import com.owindev.gcs.core.domain.route.RouteEditing.withEnd
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointAdded
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointDeleted
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointMoved
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Edits the [RouteDraft] (REQ-061), shows it judged around the active vehicle's home (REQ-055) and uploads it
 * (REQ-057). What is typed and not applied lives here, so it goes when the editor closes.
 */
@HiltViewModel
class MissionViewModel @Inject constructor(
    private val draft: RouteDraft,
    check: LiveRouteCheck,
    uploadSources: UploadSources,
) : ViewModel() {

    private val editor get() = draft.state

    /**
     * What is typed for the selected item and not applied. Compose state instead of part of [state]: a text field fed
     * through a flow, a frame late, can drop a keystroke and turn 120 m into 12 m.
     */
    internal var typed by mutableStateOf(TypedItem())
        private set

    private val cover = EditorCover(viewModelScope)

    internal val settings = SettingsEditor(
        draft = draft,
        scope = viewModelScope,
        itemUnapplied = { typed.unapplied },
        onOpen = { update(covered = true) { it.copy(selected = null) } },
    )

    internal val savedRoutes = SavedRoutesEditor(
        draft = draft,
        scope = viewModelScope,
        cover = cover,
        unapplied = { settings.unapplied },
        onReplaced = {
            typed = TypedItem()
            settings.close()
        },
    )

    internal val uploader = RouteUploader(
        draft = draft,
        sources = uploadSources,
        scope = viewModelScope,
        cover = cover,
        unapplied = { settings.unapplied },
        onUnnamed = settings::askName,
    )

    init {
        // The refused texts went with the last screen.
        editor.update { it.copy(refused = emptySet()) }
    }

    val state: StateFlow<MissionUiState> = check.of(draft.states)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), editor.value)

    fun onMapTapped(latitude: Double, longitude: Double) = edit { route.withWaypointAdded(latitude, longitude) }

    fun onWaypointMoved(item: Int, latitude: Double, longitude: Double) =
        edit(dropsPosition = true) { route.withWaypointMoved(item, latitude, longitude) }

    /** Selects the take off or a waypoint; the end has nothing to show. */
    fun onItemSelected(item: Int) = update { current ->
        when (current.route.items.getOrNull(item)) {
            is RouteItem.TakeOff, is RouteItem.Waypoint -> current.copy(selected = item)
            RouteItem.ReturnToLaunch, RouteItem.Land, null -> current
        }
    }

    fun onDeleteSelected() = update { current ->
        val selected = current.selected ?: return@update current
        when (val edit = current.route.withWaypointDeleted(selected)) {
            is RouteEdit.Edited -> current.copy(route = edit.route, selected = null, full = false)
            else -> current
        }
    }

    fun onEndChosen(end: RouteEnd) = edit { route.withEnd(end) }

    internal fun onItemTyping(item: Int, field: ItemField, text: String) {
        if (editor.value.selected == item) typed = typed.with(field, text)
    }

    internal fun onHemisphereChosen(item: Int, hemisphere: Hemisphere) {
        if (editor.value.selected == item) typed = typed.with(hemisphere)
    }

    /** Applies all that was typed for [item], or none of it and says which fields were refused. */
    fun onApplyTyped(item: Int) {
        val current = editor.value
        if (current.selected != item) return
        when (val result = current.route.withTyped(item, typed)) {
            is TypedResult.Applied -> {
                typed = TypedItem()
                editor.value = current.copy(route = result.route, refused = emptySet())
            }

            is TypedResult.Refused -> editor.value = current.copy(refused = result.fields)
        }
    }

    /**
     * What was typed and not applied goes with the item it was typed for, or the settings when an item opens. Nothing
     * changes while a dialog covers the editor, unless [covered] allows it.
     */
    private fun update(covered: Boolean = false, change: (MissionUiState) -> MissionUiState) {
        if (cover.covers && !covered) return
        val current = editor.value
        val changed = change(current)
        if (changed.selected == current.selected) {
            editor.value = changed
        } else {
            typed = TypedItem()
            if (changed.selected != null) settings.close()
            editor.value = changed.copy(refused = emptySet())
        }
    }

    /**
     * Applies an edit to the current route: what it touched becomes the selection, a full route says so. A drag
     * drops a position typed and not applied, or applying it later would undo the drag.
     */
    private fun edit(dropsPosition: Boolean = false, change: MissionUiState.() -> RouteEdit) = update { current ->
        when (val result = current.change()) {
            is RouteEdit.Edited -> {
                if (dropsPosition) typed = typed.withoutPosition()
                current.copy(
                    route = result.route,
                    selected = result.item.takeIf { result.route.items[it] is RouteItem.Waypoint } ?: current.selected,
                    full = false,
                    refused = if (dropsPosition) current.refused - ItemField.Position else current.refused,
                )
            }

            RouteEdit.Full -> current.copy(full = true)

            RouteEdit.NotAWaypoint, RouteEdit.InvalidPosition, RouteEdit.OutOfRange -> current
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
