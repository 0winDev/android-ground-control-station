package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandRoutes
import com.owindev.gcs.data.vehicle.command.keyedBy
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import java.net.InetSocketAddress
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * What an upload was confirmed and judged for: its [key], its [route] and the [home] it was valid on, by [address].
 * The plan, the gates and the clear all come from it, so what is judged is what is sent, to the vehicle it names.
 */
internal data class GatedUpload(val key: CommandKey, val route: Route, val home: Home, val address: InetSocketAddress)

/**
 * The gates an upload's messages pass, read under the sender's lock right before each one leaves (REQ-057, ADR 0010).
 * Each reads its source now, never a value a screen observed.
 */
internal class UploadGates @Inject constructor(
    private val keys: CommandKeys,
    private val vehicles: VehicleRepository,
    private val telemetry: TelemetryStore,
    private val landedRule: LandedRule,
    private val validator: RouteValidator,
) {

    /**
     * Before MISSION_COUNT and every item: the link's gates, the key the upload was confirmed on (REQ-050), a live
     * HEARTBEAT under [MAX_HEARTBEAT_AGE] showing the vehicle disarmed, a fresh ON_GROUND (REQ-052), and the route valid
     * again against a fresh home equal in value to [GatedUpload.home]: home arrives about once a second, so its arrival
     * is never compared.
     */
    fun uploadRoute(upload: GatedUpload): CommandRoute {
        val systemId = upload.key.systemId
        val route = pinnedRoute(keys.keyedBy(upload.key), upload)
        if (route !is CommandRoute.Open) return route
        val vehicle = vehicles.vehicles.value[systemId]
        val known = telemetry.telemetry.value
        val fresh = vehicle?.origin == DataOrigin.LIVE && vehicle.lastHeartbeat.elapsedNow() < MAX_HEARTBEAT_AGE
        return when {
            vehicle == null || !fresh -> CommandRoute.Closed(NotSentReason.VehicleStateStale)

            vehicle.state.armed -> CommandRoute.Closed(NotSentReason.Armed)

            !landedRule.isOnGround(known[systemId]) -> CommandRoute.Closed(NotSentReason.NotLanded)

            else -> when (val verdict = validator.judge(upload.route, systemId, known)) {
                is RouteVerdict.Valid ->
                    if (verdict.home.value == upload.home) route else CommandRoute.Closed(NotSentReason.HomeMoved)

                is RouteVerdict.Invalid, is RouteVerdict.NotJudged -> CommandRoute.Closed(NotSentReason.RouteNotValid)
            }
        }
    }

    /**
     * Before every MISSION_CLEAR_ALL: the link's gates only, since a clear still removes a partial mission after a route
     * edit, an arm or a take off. A key change, which also comes with a LOST or a new session, ends the clear instead
     * ([MissionUploadMachine.CLEAR_STOPS]).
     */
    fun clearRoute(upload: GatedUpload): CommandRoute = pinnedRoute(keys, upload)

    /** The route to the upload's vehicle, open only to the address it started on: answers come only from there. */
    private fun pinnedRoute(routes: CommandRoutes, upload: GatedUpload): CommandRoute =
        when (val route = routes.routeTo(upload.key.systemId)) {
            is CommandRoute.Open ->
                if (route.address == upload.address) route else CommandRoute.Closed(NotSentReason.RouteChanged)

            is CommandRoute.Closed -> route
        }

    companion object {
        /**
         * The disarmed state is believed for 1.5 HEARTBEAT periods (1 Hz): a vehicle armed from the transmitter stays
         * ON_GROUND, so only its next HEARTBEAT shows the arm, and one lost HEARTBEAT closes the gate.
         */
        val MAX_HEARTBEAT_AGE: Duration = 1.5.seconds
    }
}
