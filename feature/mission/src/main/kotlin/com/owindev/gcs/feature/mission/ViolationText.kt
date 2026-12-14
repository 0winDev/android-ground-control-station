package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.RouteViolation
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.roundToInt

/** A violation in words, with its numbers (REQ-055). */
// At most three arguments: the copy a spread makes is nothing.
@Suppress("SpreadOperator")
@Composable
internal fun ViolationNote(violation: RouteViolation, route: Route) {
    val words = violation.words(route, LocalConfiguration.current.locales[0]) ?: return
    Text(
        text = stringResource(words.id, *words.args.toTypedArray()),
        modifier = Modifier.padding(horizontal = GcsTheme.spacing.chipPadding),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

internal data class ViolationWords(@param:StringRes val id: Int, val args: List<Any> = emptyList())

/**
 * The item of the route whose row says this violation; `null` for one of the route as a whole, and for a leg, which the
 * map shows: the waypoint at its end outside the geofence already says why.
 */
internal val RouteViolation.item: Int?
    get() = when (this) {
        is RouteViolation.FirstNotTakeOff -> item

        is RouteViolation.LastNotReturnOrLand -> item

        is RouteViolation.MisplacedTakeOff -> item

        is RouteViolation.MisplacedEnd -> item

        is RouteViolation.AltitudeOutOfRange -> item

        is RouteViolation.HoldOutOfRange -> item

        is RouteViolation.OutsideGeofence -> item

        RouteViolation.Empty,
        RouteViolation.GeofenceTooLarge,
        is RouteViolation.TooManyItems,
        is RouteViolation.LegOutsideGeofence,
        -> null
    }

internal val RouteViolation.isOfTheRoute: Boolean
    get() = item == null && this !is RouteViolation.LegOutsideGeofence

// One string per violation; splitting the table would only hide which violations it covers.
@Suppress("CyclomaticComplexMethod")
internal fun RouteViolation.words(route: Route, locale: Locale): ViolationWords? = when (this) {
    RouteViolation.Empty -> ViolationWords(R.string.mission_violation_empty)

    is RouteViolation.TooManyItems ->
        ViolationWords(R.string.mission_violation_too_many_items, listOf(count, RouteLimits.MAX_ITEMS))

    RouteViolation.GeofenceTooLarge -> ViolationWords(
        R.string.mission_violation_geofence_too_large,
        listOf(RouteLimits.MAX_GEOFENCE_RADIUS_METRES.roundToInt()),
    )

    is RouteViolation.FirstNotTakeOff -> ViolationWords(R.string.mission_violation_first_not_take_off)

    is RouteViolation.LastNotReturnOrLand -> ViolationWords(R.string.mission_violation_last_not_end)

    is RouteViolation.MisplacedTakeOff -> ViolationWords(R.string.mission_violation_misplaced_take_off)

    is RouteViolation.MisplacedEnd -> ViolationWords(R.string.mission_violation_misplaced_end)

    is RouteViolation.AltitudeOutOfRange -> ViolationWords(
        R.string.mission_violation_altitude,
        listOf(RouteLimits.MIN_ALTITUDE_METRES.roundToInt(), RouteLimits.MAX_ALTITUDE_METRES.roundToInt()),
    )

    is RouteViolation.HoldOutOfRange ->
        ViolationWords(R.string.mission_violation_hold, listOf(RouteLimits.MAX_HOLD_SECONDS.roundToInt()))

    is RouteViolation.OutsideGeofence -> outsideWords(route, locale)

    is RouteViolation.LegOutsideGeofence -> null
}

/** The waypoint by the number its row and its marker have. */
private fun RouteViolation.OutsideGeofence.outsideWords(route: Route, locale: Locale): ViolationWords {
    val number = route.items.take(item + 1).count { it is RouteItem.Waypoint }
    val distance = distanceMetres
    return when {
        distance == null -> ViolationWords(R.string.mission_violation_off_the_globe, listOf(number))

        distance > MAX_SHOWN_METRES -> ViolationWords(R.string.mission_violation_outside_far, listOf(number))

        else -> ViolationWords(
            R.string.mission_violation_outside,
            listOf(
                number,
                decimalText(shownOver(distance, route.geofenceRadiusMetres), RADIUS_DECIMALS, locale),
                decimalText(route.geofenceRadiusMetres, RADIUS_DECIMALS, locale),
            ),
        )
    }
}

/** In whole metres, or rounded up with decimals where whole ones would read "500 m > 500 m". */
private fun shownOver(distance: Double, radius: Double): Double {
    val whole = distance.roundToInt().toDouble()
    return if (whole > radius) {
        whole
    } else {
        BigDecimal.valueOf(distance).setScale(RADIUS_DECIMALS, RoundingMode.CEILING).toDouble()
    }
}
