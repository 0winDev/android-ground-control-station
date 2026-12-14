package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.legMetres
import com.owindev.gcs.core.domain.telemetry.Home
import kotlin.math.roundToInt

/** One item of the route as the list shows it (REQ-061). */
internal sealed interface RouteRow {

    data class TakeOff(val altitudeMetres: Double) : RouteRow

    /** [number] is the one its marker has on the map; [leg] is `null` from a home that is unknown. */
    data class Waypoint(val number: Int, val altitudeMetres: Double, val leg: LegLength?) : RouteRow

    data class End(val end: RouteEnd) : RouteRow
}

/** A leg's length as it is shown: whole metres, then tenths of a km, and no figure past 10 km. */
internal sealed interface LegLength {

    data class Metres(val value: Int) : LegLength

    data class Kilometres(val value: Double) : LegLength

    data object Far : LegLength
}

/** A row for each of the route's items, in their order. */
internal fun routeRows(route: Route, home: Home?): List<RouteRow> {
    val legs = route.legMetres(home)
    var number = 0
    return route.items.mapIndexed { index, item ->
        when (item) {
            is RouteItem.TakeOff -> RouteRow.TakeOff(item.altitudeMetres)

            is RouteItem.Waypoint -> {
                number += 1
                RouteRow.Waypoint(number, item.altitudeMetres, legs[index]?.let(::legLength))
            }

            RouteItem.ReturnToLaunch -> RouteRow.End(RouteEnd.RETURN_TO_LAUNCH)

            RouteItem.Land -> RouteRow.End(RouteEnd.LAND)
        }
    }
}

internal fun legLength(metres: Double): LegLength = when {
    metres > MAX_SHOWN_METRES -> LegLength.Far
    metres.roundToInt() >= METRES_PER_KILOMETRE -> LegLength.Kilometres(metres / METRES_PER_KILOMETRE)
    else -> LegLength.Metres(metres.roundToInt())
}

/** Up to here a leg's length is within 4 cm ([legMetres]). */
internal const val MAX_SHOWN_METRES = 10_000.0
private const val METRES_PER_KILOMETRE = 1_000
