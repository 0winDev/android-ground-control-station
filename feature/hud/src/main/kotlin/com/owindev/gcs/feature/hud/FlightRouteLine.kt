package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.FlightRouteStatus
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteProgress
import com.owindev.gcs.core.domain.route.RouteTotal
import kotlin.time.Duration

/**
 * What the flight screen says of the route (REQ-058, REQ-060). The first three keep the route from starting, so they
 * stay shown, as a caution, until the vehicle's mission matches it.
 */
sealed interface FlightRouteLine {

    /** The vehicle's mission is not known; [failed] when its download did not finish. */
    data class NotRead(val failed: Boolean) : FlightRouteLine

    data object Differs : FlightRouteLine

    /**
     * The vehicle flies [current] of [total] items, `null` when it does not say; [staleFor] is how old that is when it
     * is stale, and [replay] says it is a recording's, never the local route's.
     */
    data class Progress(val current: Int, val total: Int?, val staleFor: Duration?, val replay: Boolean) :
        FlightRouteLine
}

/** A route with no waypoint is no route to fly. */
internal fun Route.hasWaypoint(): Boolean = items.any { it is RouteItem.Waypoint }

internal fun FlightRouteStatus.toLine(): FlightRouteLine? = when (this) {
    FlightRouteStatus.Unjudged -> null
    is FlightRouteStatus.NotRead -> FlightRouteLine.NotRead(failed)
    is FlightRouteStatus.Differs -> FlightRouteLine.Differs
    is FlightRouteStatus.Matches -> progress?.toLine(replay = false)
    is FlightRouteStatus.Replayed -> progress?.toLine(replay = true)
}

private fun RouteProgress.toLine(replay: Boolean) = FlightRouteLine.Progress(
    current = current,
    total = (total as? RouteTotal.Known)?.items,
    staleFor = staleFor?.let(::shownAge),
    replay = replay,
)
