package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.LandedState
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.every
import io.mockk.mockk
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Each gate fails alone against a vehicle that passes all of them: disarmed, an ON_GROUND and a home just received, its
 * route valid 50 m north of home and judged on that home.
 */
@Tag("REQ-057")
class UploadGatesTest {

    private val clock = TestTimeSource()
    private var route: CommandRoute = CommandRoute.Open(VEHICLE_ADDRESS)
    private var currentKey: CommandKey? = KEY
    private val keys = object : CommandKeys {
        override val commandKey = MutableStateFlow<CommandKey?>(KEY)

        override val currentKey: CommandKey?
            get() = this@UploadGatesTest.currentKey

        override fun routeTo(systemId: SystemId): CommandRoute =
            if (systemId == SYSTEM) route else CommandRoute.Closed(NotSentReason.NotActiveVehicle)
    }
    private val vehicleRepository: VehicleRepository = mockk()
    private val vehicles = MutableStateFlow(mapOf(SYSTEM to vehicle(armed = false)))
    private val telemetryStore: TelemetryStore = mockk()
    private val telemetry = MutableStateFlow(mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND)))

    private lateinit var gates: UploadGates

    @BeforeEach
    fun setUp() {
        every { vehicleRepository.vehicles } returns vehicles
        every { telemetryStore.telemetry } returns telemetry
        gates = UploadGates(keys, vehicleRepository, telemetryStore, LandedRule(), RouteValidator(clock))
    }

    @Test
    fun `GIVEN every gate open WHEN a count is about to leave THEN its route is open`() {
        val upload = UPLOAD

        val result = gates.countRoute(upload)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link's route closed WHEN a count is about to leave THEN closed with its reason`() {
        route = CommandRoute.Closed(NotSentReason.LinkLost)

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.LinkLost)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the vehicle on another address WHEN a count is about to leave THEN the route changed`() {
        route = CommandRoute.Open(OTHER_ADDRESS)

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.RouteChanged)
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN another key WHEN a count is about to leave THEN the key changed`() {
        currentKey = KEY.copy(connection = KEY.connection + 1)

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.KeyChanged)
    }

    @Test
    fun `GIVEN the vehicle armed WHEN a count is about to leave THEN armed`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = true))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.Armed)
    }

    @Test
    fun `GIVEN no HEARTBEAT of the vehicle WHEN a count is about to leave THEN its state is unknown`() {
        vehicles.value = emptyMap()

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.VehicleStateStale)
    }

    @Test
    fun `GIVEN a disarmed HEARTBEAT 1,5 s old WHEN a count is about to leave THEN its state is unknown`() {
        clock += UploadGates.MAX_HEARTBEAT_AGE
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.VehicleStateStale)
    }

    @Test
    fun `GIVEN a disarmed HEARTBEAT just under 1,5 s old WHEN a count is about to leave THEN it is open`() {
        clock += UploadGates.MAX_HEARTBEAT_AGE - 1.milliseconds
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Tag("REQ-037")
    @Test
    fun `GIVEN a disarmed HEARTBEAT from a replay WHEN a count is about to leave THEN state unknown`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false).copy(origin = DataOrigin.REPLAY))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.VehicleStateStale)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN an upload for another system ID WHEN its count and its clear are about to leave THEN neither goes`() {
        val upload = UPLOAD.copy(key = CommandKey(SystemId(2), KEY.connection))

        val result = listOf(gates.countRoute(upload), gates.clearRoute(upload))

        result shouldBeEqualTo List(2) { CommandRoute.Closed(NotSentReason.NotActiveVehicle) }
    }

    @Tag("REQ-052")
    @Test
    fun `GIVEN an ON_GROUND 1 s old during a transfer WHEN an item is about to leave THEN it is open`() {
        val landed = Timed(LandedState.ON_GROUND, clock.markNow())
        clock += ONE_SECOND
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND).copy(landed = landed))

        val result = gates.itemRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN a HEARTBEAT showing an arm during a transfer WHEN an item is about to leave THEN armed`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = true))

        val result = gates.itemRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.Armed)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN the same home 4 s old during a transfer WHEN an item is about to leave THEN it is open`() {
        val home = Timed(HOME, clock.markNow())
        clock += HOME_SLOWED
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND).copy(home = home))

        val result = gates.itemRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home moved 1 m during a transfer WHEN an item is about to leave THEN home moved`() {
        val moved = HOME.copy(latitude = HOME.latitude + ONE_METRE_NORTH)
        telemetry.value = mapOf(SYSTEM to telemetryOf(moved, LandedState.ON_GROUND))

        val result = gates.itemRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.HomeMoved)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home forgotten or from a replay during a transfer WHEN an item is about to leave THEN state unknown`() {
        val forgotten = telemetryOf(HOME, LandedState.ON_GROUND).copy(home = null)
        val replayed = telemetryOf(HOME, LandedState.ON_GROUND).copy(origin = DataOrigin.REPLAY)

        val result = listOf(forgotten, replayed).map {
            telemetry.value = mapOf(SYSTEM to it)
            gates.itemRoute(UPLOAD)
        }

        result shouldBeEqualTo List(2) { CommandRoute.Closed(NotSentReason.VehicleStateStale) }
    }

    @Tag("REQ-052")
    @Test
    fun `GIVEN the vehicle in the air WHEN a count is about to leave THEN not landed`() {
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.IN_AIR))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotLanded)
    }

    @Tag("REQ-052")
    @Test
    fun `GIVEN an ON_GROUND 0,5 s old WHEN a count is about to leave THEN not landed`() {
        clock += LANDED_MAX_AGE

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotLanded)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN a home 3 s old and a fresh ON_GROUND WHEN a count is about to leave THEN not valid`() {
        val home = Timed(HOME, clock.markNow())
        clock += HOME_MAX_AGE
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND).copy(home = home))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.RouteNotValid)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN a route no longer valid WHEN a count is about to leave THEN not valid`() {
        val tooHigh = Route(listOf(RouteItem.TakeOff(altitudeMetres = 121.0), RouteItem.ReturnToLaunch))

        val result = gates.countRoute(UPLOAD.copy(route = tooHigh))

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.RouteNotValid)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home moved 1 m with the route still valid WHEN a count is about to leave THEN home moved`() {
        val moved = HOME.copy(latitude = HOME.latitude + ONE_METRE_NORTH)
        telemetry.value = mapOf(SYSTEM to telemetryOf(moved, LandedState.ON_GROUND))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.HomeMoved)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN the same home arriving again WHEN a count is about to leave THEN its route is open`() {
        clock += HOME_PERIOD
        telemetry.value = mapOf(SYSTEM to telemetryOf(HOME, LandedState.ON_GROUND))

        val result = gates.countRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN an armed vehicle in the air with no home WHEN a clear is about to leave THEN it is open`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = true))
        val inAir = Timed(LandedState.IN_AIR, clock.markNow())
        telemetry.value = mapOf(SYSTEM to Telemetry(DataOrigin.LIVE, landed = inAir))

        val result = gates.clearRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN another key WHEN a clear is about to leave THEN the key changed`() {
        currentKey = KEY.copy(connection = KEY.connection + 1)

        val result = gates.clearRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.KeyChanged)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link's route closed WHEN a clear is about to leave THEN closed with its reason`() {
        route = CommandRoute.Closed(NotSentReason.Replay)

        val result = gates.clearRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.Replay)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the vehicle on another address WHEN a clear is about to leave THEN the route changed`() {
        route = CommandRoute.Open(OTHER_ADDRESS)

        val result = gates.clearRoute(UPLOAD)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.RouteChanged)
    }

    private fun telemetryOf(home: Home, landed: LandedState) = Telemetry(
        origin = DataOrigin.LIVE,
        home = Timed(home, clock.markNow()),
        landed = Timed(landed, clock.markNow()),
    )

    private fun vehicle(armed: Boolean) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, LOITER, armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = clock.markNow(),
        origin = DataOrigin.LIVE,
    )

    private companion object {
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_555)
        val OTHER_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_556)
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
        val LANDED_MAX_AGE = 500.milliseconds
        val HOME_MAX_AGE = 3.seconds
        val HOME_PERIOD = 400.milliseconds
        val ONE_SECOND = 1.seconds
        val HOME_SLOWED = 4.seconds
        val LOITER = FlightMode.Named("Loiter")
        const val ONE_METRE_NORTH = 0.000009
        const val FIFTY_METRES_NORTH = 0.00045
        val ROUTE = Route(
            listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(
                    latitude = HOME.latitude + FIFTY_METRES_NORTH,
                    longitude = HOME.longitude,
                    altitudeMetres = 20.0,
                    holdSeconds = 0.0,
                ),
                RouteItem.ReturnToLaunch,
            ),
        )
        val UPLOAD = GatedUpload(KEY, ROUTE, HOME, VEHICLE_ADDRESS)
    }
}
