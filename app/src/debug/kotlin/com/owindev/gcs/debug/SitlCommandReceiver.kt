package com.owindev.gcs.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.preflight.PreflightRepository
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteProgressRule
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionComparison
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.TakeOffAltitudeRule
import com.owindev.gcs.data.vehicle.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends one command from adb for the SITL check, through the same [CommandRepository] and vetoes as the app; the
 * repository logs the result.
 *
 * ```
 * adb shell am broadcast -a com.owindev.gcs.debug.SEND_COMMAND --es command rtl --ei systemId 1 -p com.owindev.gcs
 * ```
 *
 * A take off is `--es command takeoff --ef altitude 10`; without `--ef altitude` it goes to the rule's default. An
 * arm acknowledges nothing unless `--ez acknowledgeAmbers true` acknowledges every amber pre-flight item of the check
 * judged now, as the operator would on the checklist (#106); red items still refuse it.
 *
 * `--es command upload` uploads a route through the [RouteUploadRepository] (#152): a take off to 10 m, five
 * waypoints (or `--ei waypoints <n>`) 30 m around the vehicle's home at 20 m, then RTL; `--es command stop-upload`
 * stops it as the operator.
 *
 * `--es command read-mission` reads the vehicle's mission again (#153) and logs how it compares with the last route
 * uploaded from here: the result, then each difference by item number and field, never a position.
 *
 * `--es command start-route` starts the last route uploaded from here (#155), with `--ez acknowledgeAmbers true` as an
 * arm takes it; the repository logs the result, a gate's reason included. `--es command follow-progress` logs the
 * route's progress each time it changes, for 10 min, with no vehicle key needed.
 *
 * `--es command save-route --es name <name> --ef latitude <deg> --ef longitude <deg>` keeps the same route around that
 * point in the [SavedRouteRepository] (#154), with no vehicle needed; `--es command list-routes` logs each kept route's
 * id, item count and geofence radius, never its name or a position.
 *
 * `--es command remove-key-then-arm` starts removing the link's key through the [SigningKeyRepository] and asks for an
 * arm right behind it (#242), an order no hand can time: the removal holds the key action from its first line, so the
 * arm is logged as refused, and the removal's result is logged too.
 */
@AndroidEntryPoint
class SitlCommandReceiver : BroadcastReceiver() {

    @Inject
    lateinit var commands: CommandRepository

    @Inject
    lateinit var altitudeRule: TakeOffAltitudeRule

    @Inject
    lateinit var preflight: PreflightRepository

    @Inject
    lateinit var uploads: RouteUploadRepository

    @Inject
    lateinit var telemetry: TelemetryRepository

    @Inject
    lateinit var missionReads: MissionReadRepository

    @Inject
    lateinit var vehicles: VehicleRepository

    @Inject
    lateinit var comparator: MissionComparator

    @Inject
    lateinit var savedRoutes: SavedRouteRepository

    @Inject
    lateinit var signingKeys: SigningKeyRepository

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra(EXTRA_COMMAND)
        if (command == "follow-progress") {
            scope.launch { followProgress() }
            return
        }
        val storage: (suspend () -> Unit)? = when (command) {
            "save-route" -> { -> saveRoute(intent) }
            "list-routes" -> ::listRoutes
            else -> null
        }
        if (storage != null) {
            val broadcast = goAsync()
            scope.launch {
                try {
                    storage()
                } finally {
                    broadcast.finish()
                }
            }
            return
        }
        val systemId = intent.getIntExtra(EXTRA_SYSTEM_ID, NO_SYSTEM_ID)
        val send: (suspend (CommandKey) -> CommandResult?)? = when (command) {
            "arm" -> { key ->
                commands.arm(key, acknowledgementsFor(key.systemId, intent.getBooleanExtra(EXTRA_ACKNOWLEDGE, false)))
            }

            "remove-key-then-arm" -> { key ->
                // Undispatched: the removal is admitted before the arm is asked for.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    Log.i(TAG, "Key removal: ${signingKeys.remove()}")
                }
                commands.arm(key, acknowledgementsFor(key.systemId, intent.getBooleanExtra(EXTRA_ACKNOWLEDGE, false)))
            }

            "rtl" -> commands::returnToLaunch

            "land" -> commands::land

            "takeoff" -> { key ->
                commands.takeOff(key, intent.getFloatExtra(EXTRA_ALTITUDE, altitudeRule.defaultMetres))
            }

            "upload" -> { key ->
                val home = withTimeoutOrNull(HOME_WAIT) {
                    telemetry.activeTelemetry.first { it?.home != null }
                }?.home?.value
                val waypoints = intent.getIntExtra(EXTRA_WAYPOINTS, WAYPOINTS).coerceIn(WAYPOINT_RANGE)
                // Not awaited: the system delivers the next broadcast, a stop-upload, only once this one finishes.
                home?.let {
                    val route = routeAround(it, waypoints)
                    lastRoute = route
                    scope.launch { uploads.upload(key, route) }
                }
                    ?: Log.w(TAG, "No home to build the route around")
                null
            }

            "stop-upload" -> { _ ->
                uploads.stop()
                null
            }

            "start-route" -> { key ->
                val acknowledged = acknowledgementsFor(key.systemId, intent.getBooleanExtra(EXTRA_ACKNOWLEDGE, false))
                // Not awaited: an rtl or land broadcast during the start's read must reach the repository at once.
                lastRoute?.let { route -> scope.launch { commands.startRoute(key, route, acknowledged) } }
                    ?: Log.w(TAG, "No route uploaded from here to start")
                null
            }

            "read-mission" -> { _ ->
                missionReads.readAgain()
                // Not awaited either: a read of 160 items can take minutes.
                scope.launch { logComparison() }
                null
            }

            else -> null
        }
        if (send == null || systemId !in SYSTEM_IDS) {
            Log.w(
                TAG,
                "Expected --es $EXTRA_COMMAND arm|remove-key-then-arm|rtl|land|takeoff|upload|stop-upload|" +
                    "read-mission|start-route " +
                    "(or save-route|list-routes, with no system id) " +
                    "--ei $EXTRA_SYSTEM_ID 1..255",
            )
            return
        }
        val broadcast = goAsync()
        scope.launch {
            try {
                send(keyFor(SystemId(systemId)))
            } finally {
                broadcast.finish()
            }
        }
    }

    private suspend fun saveRoute(intent: Intent) {
        val name = RouteName.of(intent.getStringExtra(EXTRA_NAME).orEmpty())
        val latitude = intent.getFloatExtra(EXTRA_LATITUDE, Float.NaN).toDouble()
        val longitude = intent.getFloatExtra(EXTRA_LONGITUDE, Float.NaN).toDouble()
        if (name == null || latitude.isNaN() || longitude.isNaN()) {
            Log.w(TAG, "Expected --es $EXTRA_NAME <name> --ef $EXTRA_LATITUDE <deg> --ef $EXTRA_LONGITUDE <deg>")
            return
        }
        val waypoints = intent.getIntExtra(EXTRA_WAYPOINTS, WAYPOINTS).coerceIn(WAYPOINT_RANGE)
        val result = savedRoutes.save(name, routeAround(Home(latitude, longitude, altitudeMsl = 0.0), waypoints))
        Log.i(TAG, "Save: $result")
    }

    private suspend fun listRoutes() {
        val routes = savedRoutes.routes.first()
        Log.i(TAG, "${routes.size} saved routes")
        routes.forEach {
            Log.i(TAG, "Route ${it.id.value}: ${it.route.items.size} items, ${it.route.geofenceRadiusMetres} m")
        }
    }

    /** The read's end, compared with [lastRoute] on the key current then. */
    private suspend fun followProgress() {
        val rule = RouteProgressRule()
        Log.i(TAG, "Following the route's progress for $PROGRESS_WAIT")
        withTimeoutOrNull(PROGRESS_WAIT) {
            combine(vehicles.vehicles, vehicles.activeSystemId, telemetry.activeTelemetry) { known, active, telemetry ->
                // Whole seconds, so a stale progress is one line a second, not one per message.
                rule.progressOf(active?.let(known::get), telemetry)
                    ?.let { it.copy(staleFor = it.staleFor?.inWholeSeconds?.seconds) }
            }.distinctUntilChanged().collect { Log.i(TAG, "Progress: $it") }
        }
        Log.i(TAG, "Stopped following the route's progress")
    }

    private suspend fun logComparison() {
        val started = TimeSource.Monotonic.markNow()
        val read = withTimeoutOrNull(READ_WAIT) { missionReads.read.first(::isEnded) }
        val took = started.elapsedNow()
        val route = lastRoute
        when {
            read == null -> Log.w(TAG, "No read ended in $READ_WAIT")

            read is MissionRead.Unknown -> Log.w(TAG, "Read in $took: ${read.reason}")

            route == null -> Log.i(TAG, "Read in $took; no route uploaded from here to compare")

            else -> when (val comparison = comparator.compare(route, read, commands.commandKey.value)) {
                is MissionComparison.Differs ->
                    Log.w(TAG, "Read in $took: differs, ${comparison.differences.joinToString()}")

                else -> Log.i(TAG, "Read in $took: $comparison")
            }
        }
    }

    private fun isEnded(read: MissionRead): Boolean =
        read is MissionRead.Read || (read as? MissionRead.Unknown)?.reason is UnknownReason.Failed

    /** The current key, aimed at [systemId]: one that is not the active vehicle is refused before the key counts. */
    private fun keyFor(systemId: SystemId): CommandKey =
        commands.commandKey.value?.copy(systemId = systemId) ?: CommandKey(systemId, NO_CONNECTION)

    private fun acknowledgementsFor(systemId: SystemId, acknowledgeAmbers: Boolean): PreflightAcknowledgements {
        if (!acknowledgeAmbers) return PreflightAcknowledgements()
        val check = preflight.checkFor(systemId)
        val now = TimeSource.Monotonic.markNow()
        return check.ambers.fold(PreflightAcknowledgements()) { acknowledged, item ->
            acknowledged.acknowledge(item, check, now)
        }
    }

    /** Five waypoints on a circle around [home], each leg well inside REQ-055's 500 m geofence. */
    private fun routeAround(home: Home, count: Int): Route {
        val metresPerDegreeLongitude = METRES_PER_DEGREE * cos(Math.toRadians(home.latitude))
        val waypoints = List(count) { index ->
            val bearing = 2 * PI * index / count
            RouteItem.Waypoint(
                latitude = home.latitude + RADIUS_METRES * cos(bearing) / METRES_PER_DEGREE,
                longitude = home.longitude + RADIUS_METRES * sin(bearing) / metresPerDegreeLongitude,
                altitudeMetres = WAYPOINT_ALTITUDE_METRES,
                holdSeconds = 0.0,
            )
        }
        return Route(listOf(RouteItem.TakeOff(TAKE_OFF_METRES)) + waypoints + RouteItem.ReturnToLaunch)
    }

    private companion object {
        /** A receiver lives for one broadcast: the route a later read-mission or start-route uses outlives it. */
        @Volatile
        var lastRoute: Route? = null

        /** Longer than a read of REQ-055's 160 items may take (ADR 0010: 484.5 s). */
        val READ_WAIT = 9.minutes

        val PROGRESS_WAIT = 10.minutes
        const val TAG = "SitlCommandReceiver"
        const val WAYPOINTS = 5

        /** A take off and an RTL besides them make REQ-055's 160 items at most. */
        val WAYPOINT_RANGE = 1..158
        const val RADIUS_METRES = 30.0
        const val TAKE_OFF_METRES = 10.0
        const val WAYPOINT_ALTITUDE_METRES = 20.0
        const val METRES_PER_DEGREE = 111_320.0
        val HOME_WAIT = 3.seconds
        const val EXTRA_COMMAND = "command"
        const val EXTRA_SYSTEM_ID = "systemId"
        const val EXTRA_ALTITUDE = "altitude"
        const val EXTRA_ACKNOWLEDGE = "acknowledgeAmbers"
        const val EXTRA_WAYPOINTS = "waypoints"
        const val EXTRA_NAME = "name"
        const val EXTRA_LATITUDE = "latitude"
        const val EXTRA_LONGITUDE = "longitude"
        const val NO_SYSTEM_ID = 0
        const val NO_CONNECTION = -1L
        val SYSTEM_IDS = 1..255
    }
}
