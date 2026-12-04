package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.vehicle.SystemId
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

/** What an upload was confirmed and judged for: its [key], its [route] and the [home] it was valid on, by [address]. */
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
     * Before MISSION_COUNT and every item: the link's gates, the key the upload was confirmed on (REQ-050), a HEARTBEAT
     * showing the vehicle disarmed, a fresh ON_GROUND (REQ-052), and the route valid again against a fresh home equal
     * in value to [GatedUpload.home]: home arrives about once a second, so its arrival is never compared.
     */
    fun forUpload(upload: GatedUpload): CommandRoutes = UploadRoutes(upload)

    /**
     * Before every MISSION_CLEAR_ALL: the link's gates only, since a clear still removes a partial mission after a key
     * change, a route edit, an arm or a take off.
     */
    fun forClear(address: InetSocketAddress): CommandRoutes = PinnedRoutes(keys, address)

    // A class, not a fun-interface lambda: lint's ExperimentalDetector crashes on one (#99).
    private inner class UploadRoutes(private val upload: GatedUpload) : CommandRoutes {

        private val pinned = PinnedRoutes(keys.keyedBy(upload.key), upload.address)

        override fun routeTo(systemId: SystemId): CommandRoute {
            val route = pinned.routeTo(systemId)
            if (route !is CommandRoute.Open) return route
            val known = telemetry.telemetry.value
            return when {
                vehicles.vehicles.value[systemId]?.state?.armed != false -> CommandRoute.Closed(NotSentReason.Armed)

                !landedRule.isOnGround(known[systemId]) -> CommandRoute.Closed(NotSentReason.NotLanded)

                else -> when (val verdict = validator.judge(upload.route, systemId, known)) {
                    is RouteVerdict.Valid ->
                        if (verdict.home.value == upload.home) route else CommandRoute.Closed(NotSentReason.HomeMoved)

                    is RouteVerdict.Invalid, is RouteVerdict.NotJudged -> CommandRoute.Closed(
                        NotSentReason.RouteNotValid,
                    )
                }
            }
        }
    }
}

/** [routes], open only to [address], the one the upload started on: answers come only from there (REQ-043). */
// A class, not a fun-interface lambda: lint's ExperimentalDetector crashes on one (#99).
private class PinnedRoutes(private val routes: CommandRoutes, private val address: InetSocketAddress) : CommandRoutes {

    override fun routeTo(systemId: SystemId): CommandRoute = when (val route = routes.routeTo(systemId)) {
        is CommandRoute.Open -> if (route.address == address) route else CommandRoute.Closed(NotSentReason.RouteChanged)
        is CommandRoute.Closed -> route
    }
}
