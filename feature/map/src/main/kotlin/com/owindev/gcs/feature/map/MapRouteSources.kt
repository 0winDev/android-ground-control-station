package com.owindev.gcs.feature.map

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.replay.ReplayRepository
import com.owindev.gcs.core.domain.route.FlightRouteJudge
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.FlightRouteStatus
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** What the flight route and its progress marks come from, and the rules that judge them. */
class MapRouteSources @Inject constructor(
    private val planned: FlightRouteSource,
    private val replay: ReplayRepository,
    internal val reads: MissionReadRepository,
    internal val commands: CommandRepository,
    private val judge: FlightRouteJudge,
) {

    /** The editor's route, only with a waypoint and never during a replay. */
    internal val drawnRoute: Flow<Route?>
        get() = combine(planned.flightRoute, replay.state) { flight, replayed ->
            flight.route.takeIf { route ->
                replayed.origin == DataOrigin.LIVE && route.items.any { it is RouteItem.Waypoint }
            }
        }

    /**
     * The marks on [route] (REQ-060): only for a vehicle heard live whose mission, as read on [key], matches it, so a
     * link lost, which moves the key, removes them; so does a vehicle that counts other items than the route's.
     */
    internal fun progressOf(
        route: Route?,
        vehicle: Vehicle?,
        telemetry: Telemetry?,
        read: MissionRead,
        key: CommandKey?,
    ): MapProgress? = (judge.judge(route, vehicle, telemetry, read, key) as? FlightRouteStatus.Matches)?.progress
        ?.let { MapProgress(it.current, it.staleFor?.let(::shownAge)) }
}
