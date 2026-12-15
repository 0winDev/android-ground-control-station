package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.unresolved
import com.owindev.gcs.core.domain.telemetry.LandedState
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import kotlinx.coroutines.flow.StateFlow

/**
 * The start of the route, [name]d by the operator or not yet, on the vehicle [systemId] (REQ-060): it can be confirmed
 * only while [hold] is `null`, judged again when it is; [airborne] when that vehicle last said it is off the ground.
 */
data class StartOffer(val name: String?, val systemId: Int, val hold: StartHold?, val airborne: Boolean = false)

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
 * The start of [flight] on [key], held by the screen's own reasons first, then by what the command service says of it
 * ([refusalNow]); `null` with no route to fly.
 */
internal fun startOfferOf(
    flight: FlightRoute,
    key: CommandKey,
    upload: UploadState?,
    otherPending: Boolean,
    refusalNow: (Route) -> NotSentReason?,
): StartOffer? {
    if (!flight.route.hasWaypoint()) return null
    val hold = when {
        upload?.unresolved.orEmpty().any { it.key.systemId == key.systemId } -> StartHold.IncompleteMission
        flight.name == null -> StartHold.Unnamed
        else -> refusalNow(flight.route)?.let { StartHold.NotSent(it, otherPending) }
    }
    return StartOffer(flight.name?.text, key.systemId.value, hold)
}

/** Judges the route's start on fresh values, the screen's holds and the command service's gates, whenever asked. */
internal class StartJudge(
    private val flight: StateFlow<FlightRoute?>,
    private val commands: CommandRepository,
    private val uploads: RouteUploadRepository,
    private val telemetry: TelemetryRepository,
    private val acknowledgements: StateFlow<PreflightAcknowledgements>,
) {

    /** `null` while no route with a waypoint or no live vehicle is known. */
    fun now(): StartOffer? {
        val key = commands.commandKey.value
        val route = flight.value
        if (key == null || route == null) return null
        return startOfferOf(route, key, uploads.state.value, otherPending = commands.pending.value != null) {
            commands.startRefusalNow(key, it, acknowledgements.value)
        }
            ?.copy(airborne = telemetry.activeTelemetry.value?.landed?.value in AIRBORNE)
    }

    /** Only [confirmed], the route and the name its slide showed, while nothing holds it. */
    fun canStart(confirmed: FlightRoute?): Boolean =
        confirmed == flight.value && now()?.let { it.opensSheet && it.hold == null } == true
}

/** Whether its sheet opens: confirmable now, or held only by the pre-flight check its checklist shows. */
internal val StartOffer.opensSheet: Boolean
    get() = !airborne && (hold == null || hold.toUnavailable().isPreflight())

/** The pre-flight holds as arm's, so the checklist treats both alike. */
internal fun StartHold.toUnavailable(): CommandUnavailable = when (val reason = (this as? StartHold.NotSent)?.reason) {
    is NotSentReason.PreflightRed -> CommandUnavailable.PreflightRed(reason.items.size)
    is NotSentReason.PreflightUnacknowledged -> CommandUnavailable.CautionsToAcknowledge
    else -> CommandUnavailable.StartHeld(this)
}

/**
 * In the air with a fresh progress of the route on screen, the line would only take room from the map. Either alone is
 * no flight: AUTO on the ground shows item 1 too (#155).
 */
internal fun StartOffer.unlessFlying(line: FlightRouteLine?): StartOffer? =
    takeUnless { airborne && line is FlightRouteLine.Progress && line.staleFor == null }

internal fun StartOffer.text(): TextArg = when {
    hold == null -> TextArg(R.string.hud_start_ready, listOf(systemId, name.orEmpty()))
    name == null -> TextArg(R.string.hud_start_refused_unnamed, listOf(systemId, hold.words()))
    else -> TextArg(R.string.hud_start_refused, listOf(systemId, hold.words(), name))
}

internal val AIRBORNE: Set<LandedState> = setOf(LandedState.TAKING_OFF, LandedState.IN_AIR, LandedState.LANDING)

internal fun StartHold.words(): TextArg = when (this) {
    StartHold.IncompleteMission -> TextArg(R.string.hud_start_incomplete_mission)

    StartHold.Unnamed -> TextArg(R.string.hud_start_unnamed)

    // Nothing was sent, so nothing failed: the first read may still be running.
    is StartHold.NotSent -> if (reason == NotSentReason.MissionReadMissing) {
        TextArg(R.string.hud_start_mission_not_read)
    } else {
        reason.words(otherPending)
    }
}
