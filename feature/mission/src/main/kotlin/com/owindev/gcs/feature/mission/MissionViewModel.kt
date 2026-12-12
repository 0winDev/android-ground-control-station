package com.owindev.gcs.feature.mission

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.route.RouteEdit
import com.owindev.gcs.core.domain.route.RouteEditing.withEnd
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointAdded
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointDeleted
import com.owindev.gcs.core.domain.route.RouteEditing.withWaypointMoved
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Holds the route being edited (REQ-061) and draws it around the active vehicle's home. The route lives here until
 * it is saved (#157): a process death loses it.
 */
@HiltViewModel
class MissionViewModel @Inject constructor(telemetry: TelemetryRepository) : ViewModel() {

    private val editor = MutableStateFlow(MissionUiState())

    val state: StateFlow<MissionUiState> = combine(
        editor,
        telemetry.activeTelemetry.map { it?.home?.value }.distinctUntilChanged(),
    ) { edited, home -> edited.copy(home = home) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), MissionUiState())

    fun onMapTapped(latitude: Double, longitude: Double) = edit { route.withWaypointAdded(latitude, longitude) }

    fun onWaypointMoved(item: Int, latitude: Double, longitude: Double) =
        edit { route.withWaypointMoved(item, latitude, longitude) }

    /** Selects the take off or a waypoint; the end has nothing to show. */
    fun onItemSelected(item: Int) = editor.update { current ->
        when (current.route.items.getOrNull(item)) {
            is RouteItem.TakeOff, is RouteItem.Waypoint -> current.copy(selected = item)
            RouteItem.ReturnToLaunch, RouteItem.Land, null -> current
        }
    }

    fun onDeleteSelected() = editor.update { current ->
        val selected = current.selected ?: return@update current
        when (val edit = current.route.withWaypointDeleted(selected)) {
            is RouteEdit.Edited -> current.copy(route = edit.route, selected = null, full = false)
            else -> current
        }
    }

    fun onEndChosen(end: RouteEnd) = edit { route.withEnd(end) }

    /** Applies an edit to the current route: what it touched becomes the selection, a full route says so. */
    private fun edit(change: MissionUiState.() -> RouteEdit) = editor.update { current ->
        when (val result = current.change()) {
            is RouteEdit.Edited -> current.copy(
                route = result.route,
                selected = result.item.takeIf { result.route.items[it] is RouteItem.Waypoint } ?: current.selected,
                full = false,
            )

            RouteEdit.Full -> current.copy(full = true)

            RouteEdit.NotAWaypoint, RouteEdit.InvalidPosition, RouteEdit.OutOfRange -> current
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
