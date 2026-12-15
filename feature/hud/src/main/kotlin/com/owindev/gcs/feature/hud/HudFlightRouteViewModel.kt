package com.owindev.gcs.feature.hud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.route.FlightRouteJudge
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn

/**
 * The route against the active vehicle's mission, and how far it flies it (REQ-058, REQ-060), judged again while shown
 * since a progress grows stale, and a link is lost or heard again, with nothing arriving. A route with no waypoint is no route. Nothing remembered is
 * shown: with nobody observing for a while, the state goes back to none.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HudFlightRouteViewModel @Inject constructor(
    flightRoutes: FlightRouteSource,
    vehicles: VehicleRepository,
    telemetryRepository: TelemetryRepository,
    reads: MissionReadRepository,
    commands: CommandRepository,
    private val judge: FlightRouteJudge,
) : ViewModel() {

    private val inputs = combine(
        combine(flightRoutes.flightRoute, reads.read, commands.commandKey) { flight, read, key ->
            Triple(flight.route.takeIf { it.hasWaypoint() }, read, key)
        },
        combine(vehicles.activeSystemId, vehicles.vehicles) { id, all -> id?.let(all::get) },
        telemetryRepository.activeTelemetry,
    ) { (route, read, key), vehicle, telemetry -> Inputs(route, vehicle, telemetry, read, key) }

    val state: StateFlow<FlightRouteLine?> = inputs
        .flatMapLatest { inputs ->
            flow {
                while (true) {
                    val line = inputs.run { judge.judge(route, vehicle, telemetry, read, key) }.toLine()
                    emit(line)
                    delay(RECHECK)
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeout = STOP_TIMEOUT), null)

    private class Inputs(
        val route: Route?,
        val vehicle: Vehicle?,
        val telemetry: Telemetry?,
        val read: MissionRead,
        val key: CommandKey?,
    )

    private companion object {
        val RECHECK: Duration = 250.milliseconds

        /** Survives a configuration change. */
        val STOP_TIMEOUT: Duration = 5.seconds

        fun Route.hasWaypoint(): Boolean = items.any { it is RouteItem.Waypoint }
    }
}
