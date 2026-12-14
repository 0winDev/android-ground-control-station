package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.route.saved.RouteName
import kotlinx.coroutines.flow.Flow

/** The route the flight screen shows: the editor's [route], with the [name] the operator gave it, if any. */
data class FlightRoute(val route: Route, val name: RouteName?)

/** Where the flight screen gets its route from, without depending on the editor. */
interface FlightRouteSource {

    /** The current route, and again after each change. */
    val flightRoute: Flow<FlightRoute>
}
