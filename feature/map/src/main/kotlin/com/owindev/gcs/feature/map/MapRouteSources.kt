package com.owindev.gcs.feature.map

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.replay.ReplayRepository
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteProgressRule
import com.owindev.gcs.core.domain.route.RouteTotal
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionComparison
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** What the flight route and its progress marks come from, and the rules that judge them. */
// One collaborator per source and rule; grouping them would only rename them.
@Suppress("LongParameterList")
class MapRouteSources @Inject constructor(
    private val planned: FlightRouteSource,
    private val replay: ReplayRepository,
    internal val reads: MissionReadRepository,
    internal val commands: CommandRepository,
    private val rule: RouteProgressRule,
    private val comparator: MissionComparator,
    private val linkLoss: LinkLossRule,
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
     * link lost, which moves the key, removes them; so does a vehicle that counts other items than the route's. A
     * MISSION_CURRENT from before the read says nothing of the mission read.
     */
    internal fun progressOf(
        route: Route?,
        vehicle: Vehicle?,
        telemetry: Telemetry?,
        read: MissionRead,
        key: CommandKey?,
    ): MapProgress? {
        val marked = vehicle?.takeIf {
            route != null &&
                comparator.compare(route, read, key) == MissionComparison.Matches &&
                !linkLoss.isLost(it)
        }
        val progress = marked?.let {
            rule.progressOf(it, telemetry?.takeIf { kept -> kept.origin == it.origin }?.since(read))
        }
        // Another GCS may have replaced the mission since the read.
        return progress?.takeIf {
            it.total == RouteTotal.Unknown ||
                it.total == RouteTotal.Known(route?.items?.size ?: 0)
        }
            ?.let { MapProgress(it.current, it.staleFor?.let(::shownAge)) }
    }
}

private fun Telemetry.since(read: MissionRead): Telemetry = copy(
    missionCurrent = missionCurrent?.takeIf {
        // The later of the two marks has the smaller age: read it first.
        read is MissionRead.Read && it.receivedAt.elapsedNow() <= read.startedAt.elapsedNow()
    },
)
