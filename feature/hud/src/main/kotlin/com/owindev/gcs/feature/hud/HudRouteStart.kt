package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.unresolved
import com.owindev.gcs.core.domain.telemetry.LandedState
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason

/**
 * Why the route, [name]d by the operator or not yet, cannot start now on the vehicle [systemId] (REQ-060); [airborne]
 * when that vehicle last said it is off the ground.
 */
data class StartRefusal(val name: String?, val systemId: Int, val hold: StartHold, val airborne: Boolean = false)

/** What keeps a route from starting. */
sealed interface StartHold {

    /** An upload may have left this vehicle an incomplete mission, whatever a read of it says (REQ-057). */
    data object IncompleteMission : StartHold

    /** A start is confirmed by the route's name, and it has none. */
    data object Unnamed : StartHold

    /** The command service would not send it; [otherPending] as in [messageOf]. */
    data class NotSent(val reason: NotSentReason, val otherPending: Boolean) : StartHold
}

/**
 * Why [flight] cannot start on [key], the screen's own holds first, then what the command service says of it
 * ([refusalNow]); `null` when it could, or with no route to fly.
 */
internal fun startRefusalOf(
    flight: FlightRoute,
    key: CommandKey,
    upload: UploadState?,
    otherPending: Boolean,
    refusalNow: (Route) -> NotSentReason?,
): StartRefusal? {
    if (!flight.route.hasWaypoint()) return null
    val hold = when {
        upload?.unresolved.orEmpty().any { it.key.systemId == key.systemId } -> StartHold.IncompleteMission
        flight.name == null -> StartHold.Unnamed
        else -> refusalNow(flight.route)?.let { StartHold.NotSent(it, otherPending) }
    }
    return hold?.let { StartRefusal(flight.name?.text, key.systemId.value, it) }
}

/**
 * In the air with a fresh progress of the route on screen, the line would only take room from the map. Either alone is
 * no flight: AUTO on the ground shows item 1 too (#155).
 */
internal fun StartRefusal.unlessFlying(line: FlightRouteLine?): StartRefusal? =
    takeUnless { airborne && line is FlightRouteLine.Progress && line.staleFor == null }

internal fun StartRefusal.text(): TextArg = if (name == null) {
    TextArg(R.string.hud_start_refused_unnamed, listOf(systemId, hold.words()))
} else {
    TextArg(R.string.hud_start_refused, listOf(systemId, hold.words(), name))
}

internal val AIRBORNE: Set<LandedState> = setOf(LandedState.TAKING_OFF, LandedState.IN_AIR, LandedState.LANDING)

private fun StartHold.words(): TextArg = when (this) {
    StartHold.IncompleteMission -> TextArg(R.string.hud_start_incomplete_mission)

    StartHold.Unnamed -> TextArg(R.string.hud_start_unnamed)

    // Nothing was sent, so nothing failed: the first read may still be running.
    is StartHold.NotSent -> if (reason == NotSentReason.MissionReadMissing) {
        TextArg(R.string.hud_start_mission_not_read)
    } else {
        reason.words(otherPending)
    }
}
