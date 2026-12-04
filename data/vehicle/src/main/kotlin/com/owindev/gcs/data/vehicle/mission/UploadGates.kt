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
     * Before each MISSION_COUNT: the gates of [itemRoute], a fresh ON_GROUND (REQ-052), and the route judged valid
     * again (REQ-055) against a fresh home equal in value to [GatedUpload.home]: home arrives about once a second, so
     * its arrival is never compared.
     */
    fun countRoute(upload: GatedUpload): CommandRoute {
        val route = disarmedRoute(upload)
        if (route !is CommandRoute.Open) return route
        val systemId = upload.key.systemId
        val known = telemetry.telemetry.value
        return when {
            !landedRule.isOnGround(known[systemId]) -> CommandRoute.Closed(NotSentReason.NotLanded)

            else -> when (val verdict = validator.judge(upload.route, systemId, known)) {
                is RouteVerdict.Valid ->
                    if (verdict.home.value == upload.home) route else CommandRoute.Closed(NotSentReason.HomeMoved)

                is RouteVerdict.Invalid, is RouteVerdict.NotJudged -> CommandRoute.Closed(NotSentReason.RouteNotValid)
            }
        }
    }

    /**
     * Before every item: the link's gates, the key the upload was confirmed on (REQ-050), a live HEARTBEAT under
     * [MAX_HEARTBEAT_AGE] showing the vehicle disarmed, and the vehicle's last live home still [GatedUpload.home]. While
     * it receives a mission ArduCopter slows EXTENDED_SYS_STATE to about 1 Hz and HOME_POSITION to one in 4 s (#152,
     * SITL) while HEARTBEAT keeps 1 Hz: the route, a fixed copy, can only be judged otherwise on another home, and a
     * vehicle on the ground cannot leave it, nor move its home by arming, without a HEARTBEAT showing the arm.
     */
    fun itemRoute(upload: GatedUpload): CommandRoute {
        val route = disarmedRoute(upload)
        if (route !is CommandRoute.Open) return route
        val home = telemetry.telemetry.value[upload.key.systemId]?.takeIf { it.origin == DataOrigin.LIVE }?.home?.value
        return when (home) {
            null -> CommandRoute.Closed(NotSentReason.VehicleStateStale)
            upload.home -> route
            else -> CommandRoute.Closed(NotSentReason.HomeMoved)
        }
    }

    /** The link's gates, the key, and a live HEARTBEAT under [MAX_HEARTBEAT_AGE] showing the vehicle disarmed. */
    private fun disarmedRoute(upload: GatedUpload): CommandRoute {
        val route = pinnedRoute(keys.keyedBy(upload.key), upload)
        if (route !is CommandRoute.Open) return route
        val vehicle = vehicles.vehicles.value[upload.key.systemId]
        val fresh = vehicle?.origin == DataOrigin.LIVE && vehicle.lastHeartbeat.elapsedNow() < MAX_HEARTBEAT_AGE
        return when {
            vehicle == null || !fresh -> CommandRoute.Closed(NotSentReason.VehicleStateStale)
            vehicle.state.armed -> CommandRoute.Closed(NotSentReason.Armed)
            else -> route
        }
    }

    /**
     * Before every MISSION_CLEAR_ALL: the link's gates and the key only, since a clear still removes a partial mission
     * after a route edit, an arm or a take off. A key change comes with a LOST, a new session or a reboot: a clear
     * then could reach another vehicle behind the same address, or come before the mission is read back.
     */
    fun clearRoute(upload: GatedUpload): CommandRoute = pinnedRoute(keys.keyedBy(upload.key), upload)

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
