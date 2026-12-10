package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason

/** A route not valid now names its first violation (REQ-055); every other reason is one string. */
internal fun NotSentReason.words(otherPending: Boolean): TextArg =
    (this as? NotSentReason.RouteNotValidNow)?.let { routeNotValidWords(it.verdict) } ?: TextArg(text(otherPending))

/**
 * Why a route judged again before its start is not valid (REQ-055): its first violation and how many more, or why it
 * could not be judged; `null` for a valid one. Items are numbered from 1, as the vehicle and QGroundControl do.
 */
internal fun routeNotValidWords(verdict: RouteVerdict): TextArg? = when (verdict) {
    is RouteVerdict.Valid -> null

    is RouteVerdict.NotJudged -> TextArg(verdict.reason.text())

    is RouteVerdict.Invalid -> verdict.violations.firstOrNull()?.let { first ->
        val more = verdict.violations.size - 1
        if (more == 0) {
            TextArg(R.string.hud_not_sent_route_invalid_now, listOf(first.words()))
        } else {
            TextArg(R.string.hud_not_sent_route_invalid_now_more, listOf(first.words(), more))
        }
    }
}

private fun NotJudgedReason.text(): Int = when (this) {
    NotJudgedReason.NO_HOME -> R.string.hud_not_sent_route_no_home
    NotJudgedReason.STALE_HOME -> R.string.hud_not_sent_route_stale_home
    NotJudgedReason.NOT_LIVE -> R.string.hud_not_sent_route_not_live
}

// One string per violation; splitting the table would only hide which violations it covers.
@Suppress("CyclomaticComplexMethod")
private fun RouteViolation.words(): TextArg = when (this) {
    RouteViolation.Empty -> TextArg(R.string.hud_route_violation_empty)

    is RouteViolation.TooManyItems ->
        TextArg(R.string.hud_route_violation_too_many_items, listOf(count, RouteLimits.MAX_ITEMS))

    RouteViolation.GeofenceTooLarge -> TextArg(
        R.string.hud_route_violation_geofence_too_large,
        listOf(RouteLimits.MAX_GEOFENCE_RADIUS_METRES.toInt()),
    )

    is RouteViolation.FirstNotTakeOff -> TextArg(R.string.hud_route_violation_first_not_take_off, listOf(item.seq()))

    is RouteViolation.LastNotReturnOrLand -> TextArg(R.string.hud_route_violation_last_not_end, listOf(item.seq()))

    is RouteViolation.MisplacedTakeOff ->
        TextArg(R.string.hud_route_violation_misplaced_take_off, listOf(item.seq()))

    is RouteViolation.MisplacedEnd -> TextArg(R.string.hud_route_violation_misplaced_end, listOf(item.seq()))

    is RouteViolation.AltitudeOutOfRange -> TextArg(
        R.string.hud_route_violation_altitude,
        listOf(item.seq(), RouteLimits.MIN_ALTITUDE_METRES.toInt(), RouteLimits.MAX_ALTITUDE_METRES.toInt()),
    )

    is RouteViolation.HoldOutOfRange ->
        TextArg(R.string.hud_route_violation_hold, listOf(item.seq(), RouteLimits.MAX_HOLD_SECONDS.toInt()))

    is RouteViolation.OutsideGeofence ->
        TextArg(R.string.hud_route_violation_outside_geofence, listOf(item.seq()))

    is RouteViolation.LegOutsideGeofence -> from?.let {
        TextArg(R.string.hud_route_violation_leg, listOf(it.seq(), to.seq()))
    } ?: TextArg(R.string.hud_route_violation_leg_from_home, listOf(to.seq()))
}

/** A route's item index as the vehicle numbers it, after home. */
private fun Int.seq(): Int = this + 1
