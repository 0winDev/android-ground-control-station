package com.owindev.gcs.feature.map

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.time.atLeastRecheck
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

/**
 * The vehicle is drawn as live only while its link is not lost ([LinkLossRule.isLost], as the HUD judges it), its
 * position is fresh and verified ([StalenessRule], REQ-026, REQ-029); otherwise it is greyed with the reason, and with
 * the position's age when it has one. The state is built again when something arrives, when a value goes stale, at
 * the link timeout and on every whole second of a shown age, so a position never stays live past its edge.
 *
 * The editor's route is drawn with it (REQ-060), except during a replay, and marked with its progress while the
 * vehicle holds it.
 *
 * The camera follows the vehicle until the operator moves the map ([onMapPanned]) and again after [onRecenter].
 * Nothing remembered is ever shown: with nobody observing for [STOP_TIMEOUT], the state goes back to empty.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class MapViewModel @Inject constructor(
    vehicleRepository: VehicleRepository,
    telemetryRepository: TelemetryRepository,
    private val linkLossRule: LinkLossRule,
    private val staleness: StalenessRule,
    private val routeSources: MapRouteSources,
) : ViewModel() {

    private val following = MutableStateFlow(true)

    private val judged = combine(
        vehicleRepository.activeSystemId,
        vehicleRepository.vehicles,
        telemetryRepository.activeTelemetry,
        telemetryRepository.activeTrail,
    ) { activeSystemId, vehicles, telemetry, trail ->
        val vehicle = activeSystemId?.let(vehicles::get)
        flow {
            while (true) {
                emit(mapStateOf(vehicle, telemetry, trail, linkLossRule, staleness))
                val wait = untilMapChanges(vehicle, telemetry, linkLossRule, staleness)
                delay(wait?.atLeastRecheck() ?: awaitCancellation())
            }
        }
    }
        .flatMapLatest { it }

    /**
     * The route with its marks, from one flow so neither is paired with another's; judged again while shown, since it
     * grows stale with nothing arriving.
     */
    private val marked: Flow<Pair<Route?, MapProgress?>> = combine(
        routeSources.drawnRoute,
        vehicleRepository.vehicles,
        telemetryRepository.activeTelemetry,
        routeSources.reads.read,
        routeSources.commands.commandKey,
    ) { route, vehicles, telemetry, read, key ->
        flow {
            while (true) {
                val vehicle = key?.let { vehicles[it.systemId] }
                val shown = routeSources.progressOf(route, vehicle, telemetry, read, key)
                emit(route to shown)
                if (shown == null) awaitCancellation()
                delay(RECHECK)
            }
        }
    }
        .flatMapLatest { it }

    val state: StateFlow<MapUiState> = combine(judged, following, marked) { state, following, (route, progress) ->
        state.copy(following = following, route = route, progress = progress)
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(stopTimeout = STOP_TIMEOUT, replayExpiration = Duration.ZERO),
            initialValue = MapUiState(),
        )

    /** The operator moved the map: the camera stays where they left it. */
    fun onMapPanned() {
        following.value = false
    }

    fun onRecenter() {
        following.value = true
    }

    private companion object {
        /** Survives a configuration change without closing the link, as the HUD's. */
        val STOP_TIMEOUT = 5.seconds
        val RECHECK = 250.milliseconds
    }
}
