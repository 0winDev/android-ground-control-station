package com.owindev.gcs.data.vehicle.command

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.preflight.PreflightColour
import com.owindev.gcs.core.domain.preflight.PreflightItem
import com.owindev.gcs.core.domain.preflight.PreflightKind
import com.owindev.gcs.core.domain.preflight.PreflightReason
import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionDifference
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.telemetry.GlobalPosition
import com.owindev.gcs.core.domain.telemetry.GroundPositionRule
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.LandedState
import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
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
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.every
import io.mockk.mockk
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Each gate fails alone against a vehicle that passes all of them: armed on the ground at home, its HEARTBEAT, landed
 * state, position, home and MISSION_CURRENT (item 1) just received, its mission just read on the key and equal to a
 * route valid 50 m north of home, and no pre-flight refusal with the start's own acknowledgements.
 */
@Tag("REQ-060")
class RouteStartGatesTest {

    private val clock = TestTimeSource()
    private var route: CommandRoute = CommandRoute.Open(VEHICLE_ADDRESS)
    private var currentKey: CommandKey? = KEY
    private val keys = object : CommandKeys {
        override val commandKey = MutableStateFlow<CommandKey?>(KEY)

        override val currentKey: CommandKey?
            get() = this@RouteStartGatesTest.currentKey

        override fun routeTo(systemId: SystemId): CommandRoute =
            if (systemId == SYSTEM) route else CommandRoute.Closed(NotSentReason.NotActiveVehicle)
    }
    private val vehicleRepository: VehicleRepository = mockk()
    private val vehicles = MutableStateFlow(mapOf(SYSTEM to vehicle(armed = true)))
    private val telemetryStore: TelemetryStore = mockk()
    private val telemetry = MutableStateFlow(mapOf(SYSTEM to telemetryOf()))
    private var preflightRefusal: NotSentReason? = null
    private val veto = object : PreflightVeto {
        override fun refusalToArm(systemId: SystemId, acknowledged: PreflightAcknowledgements): NotSentReason? =
            if (acknowledged === STARTS_ACKNOWLEDGEMENTS) preflightRefusal else UNACKNOWLEDGED

        override fun refusalToTakeOff(systemId: SystemId): NotSentReason? = error("A start asks as an arm does")
    }
    private val read = MutableStateFlow<MissionRead>(MissionRead.Read(KEY, ROUTE_ON_BOARD, clock.markNow()))
    private val reads = object : MissionReadRepository {
        override val read = this@RouteStartGatesTest.read

        override fun readAgain() = error("The gates never read")
    }

    private lateinit var gates: RouteStartGates

    @BeforeEach
    fun setUp() {
        every { vehicleRepository.vehicles } returns vehicles
        every { telemetryStore.telemetry } returns telemetry
        gates = RouteStartGates(
            keys = keys,
            vehicles = vehicleRepository,
            telemetry = telemetryStore,
            landedRule = LandedRule(),
            groundRule = GroundPositionRule(),
            preflight = veto,
            reads = reads,
            comparator = MissionComparator(),
            validator = RouteValidator(clock),
        )
    }

    @Test
    fun `GIVEN every gate open WHEN the start is about to leave THEN its route is open`() {
        val routes = startRoutes()

        val result = routes.routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link's route closed WHEN the start is about to leave THEN closed with its reason`() {
        route = CommandRoute.Closed(NotSentReason.LinkLost)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.LinkLost)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN a start for another system ID WHEN it is about to leave THEN not the active vehicle`() {
        val routes = startRoutes()

        val result = routes.routeTo(SystemId(2))

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotActiveVehicle)
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the key moved after the read WHEN the start is about to leave THEN the key changed`() {
        currentKey = KEY.copy(connection = KEY.connection + 1)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.KeyChanged)
    }

    @Test
    fun `GIVEN no HEARTBEAT, an old one or a replayed one WHEN the start is about to leave THEN state unknown`() {
        val stale = listOf(
            emptyMap(),
            mapOf(SYSTEM to vehicle(armed = true, heardAgo = RouteStartGates.MAX_HEARTBEAT_AGE)),
            mapOf(SYSTEM to vehicle(armed = true).copy(origin = DataOrigin.REPLAY)),
        )

        val result = stale.map {
            vehicles.value = it
            startRoutes().routeTo(SYSTEM)
        }

        result shouldBeEqualTo List(3) { CommandRoute.Closed(NotSentReason.VehicleStateStale) }
    }

    @Test
    fun `GIVEN an armed HEARTBEAT just under 1,5 s old WHEN the start is about to leave THEN it is open`() {
        vehicles.value = mapOf(
            SYSTEM to vehicle(armed = true, heardAgo = RouteStartGates.MAX_HEARTBEAT_AGE - 1.milliseconds),
        )

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN the vehicle disarmed WHEN the start is about to leave THEN not armed`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotArmed)
    }

    @Tag("REQ-052")
    @Test
    fun `GIVEN the vehicle in the air by its landed state WHEN the start is about to leave THEN not on the ground`() {
        telemetry.value = mapOf(SYSTEM to telemetryOf(landed = LandedState.IN_AIR))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotLanded)
    }

    @Tag("REQ-052")
    @Test
    fun `GIVEN the vehicle 2 m above home by its position WHEN the start is about to leave THEN not on the ground`() {
        telemetry.value = mapOf(SYSTEM to telemetryOf(altitudeAboveHome = TWO_METRES))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotLanded)
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN a pre-flight item red WHEN the start is about to leave THEN closed with the pre-flight reason`() {
        preflightRefusal = NotSentReason.PreflightRed(listOf(RED_ITEM))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.PreflightRed(listOf(RED_ITEM)))
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN other acknowledgements than the start's WHEN the start is about to leave THEN unacknowledged`() {
        val routes = gates.routesFor(KEY, ROUTE, PreflightAcknowledgements())

        val result = routes.routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(UNACKNOWLEDGED)
    }

    @Test
    fun `GIVEN no read, a failed one or one running WHEN the start is about to leave THEN the read is missing`() {
        val unread = listOf(
            MissionRead.Unknown(UnknownReason.NotRead),
            MissionRead.Unknown(UnknownReason.Reading),
            MissionRead.Unknown(UnknownReason.Uploading),
        )

        val result = unread.map {
            read.value = it
            startRoutes().routeTo(SYSTEM)
        }

        result shouldBeEqualTo List(3) { CommandRoute.Closed(NotSentReason.MissionReadMissing) }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a matching read on an earlier key, new or old WHEN the start is about to leave THEN it is missing`() {
        val earlier = KEY.copy(connection = KEY.connection - 1)
        val reads = listOf(clock.markNow(), clock.markNow() - 11.seconds).map {
            MissionRead.Read(earlier, ROUTE_ON_BOARD, it)
        }

        val result = reads.map {
            read.value = it
            startRoutes().routeTo(SYSTEM)
        }

        result shouldBeEqualTo List(2) { CommandRoute.Closed(NotSentReason.MissionReadMissing) }
    }

    @Test
    fun `GIVEN a matching read started 10 s ago WHEN the start is about to leave THEN it is open`() {
        read.value = MissionRead.Read(KEY, ROUTE_ON_BOARD, clock.markNow() - 10.seconds)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN a matching read started 10 s and 1 ms ago WHEN the start is about to leave THEN it is too old`() {
        read.value = MissionRead.Read(KEY, ROUTE_ON_BOARD, clock.markNow() - 10.seconds - 1.milliseconds)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.MissionReadTooOld)
    }

    @Test
    fun `GIVEN a read holding another altitude WHEN the start is about to leave THEN the mission differs there`() {
        val climbed = VehicleItem.Known(WAYPOINT.copy(altitudeMetres = WAYPOINT.altitudeMetres + 1.0))
        read.value = MissionRead.Read(KEY, VehicleMission.Items(listOf(TAKE_OFF, climbed, RTL)), clock.markNow())

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(
            NotSentReason.MissionDiffers(listOf(MissionDifference.Altitude(item = 1))),
        )
    }

    @Test
    fun `GIVEN a read of an empty mission, as a clear leaves WHEN the start is about to leave THEN it differs`() {
        read.value = MissionRead.Read(KEY, VehicleMission.Items(emptyList()), clock.markNow())

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(
            NotSentReason.MissionDiffers(listOf(MissionDifference.ItemCount(route = 3, vehicle = 0))),
        )
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home moved 1 km south at arming WHEN the start is about to leave THEN the waypoint is outside`() {
        val moved = HOME.copy(latitude = HOME.latitude - ONE_KILOMETRE_SOUTH)
        telemetry.value = mapOf(SYSTEM to telemetryOf(home = moved))

        val result = startRoutes().routeTo(SYSTEM)

        val reason = (result as CommandRoute.Closed).reason as NotSentReason.RouteNotValidNow
        val (waypoint, leg) = (reason.verdict as RouteVerdict.Invalid).violations
        (waypoint as RouteViolation.OutsideGeofence).item shouldBeEqualTo 1
        leg shouldBeEqualTo RouteViolation.LegOutsideGeofence(null, to = 1)
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home 3 s old WHEN the start is about to leave THEN the route cannot be judged`() {
        val telemetryWithOldHome = telemetryOf().copy(home = Timed(HOME, clock.markNow() - 3.seconds))
        telemetry.value = mapOf(SYSTEM to telemetryWithOldHome)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(
            NotSentReason.RouteNotValidNow(RouteVerdict.NotJudged(NotJudgedReason.STALE_HOME)),
        )
    }

    @ParameterizedTest
    @ValueSource(ints = [2, 3])
    fun `GIVEN the current item set past 1 by another GCS WHEN the start is about to leave THEN not at item 1`(
        seq: Int,
    ) {
        telemetry.value = mapOf(SYSTEM to telemetryOf(currentSeq = seq))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotAtFirstItem(seq))
    }

    @Test
    fun `GIVEN no current item, as after a reset WHEN the start is about to leave THEN it is open`() {
        telemetry.value = mapOf(SYSTEM to telemetryOf(currentSeq = 0))

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN the vehicle disarmed and no read WHEN the start is about to leave THEN the first gate says why`() {
        vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
        read.value = MissionRead.Unknown(UnknownReason.NotRead)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Closed(NotSentReason.NotArmed)
    }

    @Test
    fun `GIVEN no MISSION_CURRENT or one 1,5 s old WHEN the start is about to leave THEN its item is unknown`() {
        val stale = listOf(
            telemetryOf().copy(missionCurrent = null),
            telemetryOf(currentAgo = RouteStartGates.MAX_CURRENT_ITEM_AGE),
        )

        val result = stale.map {
            telemetry.value = mapOf(SYSTEM to it)
            startRoutes().routeTo(SYSTEM)
        }

        result shouldBeEqualTo List(2) { CommandRoute.Closed(NotSentReason.MissionCurrentStale) }
    }

    @Test
    fun `GIVEN a MISSION_CURRENT just under 1,5 s old WHEN the start is about to leave THEN it is open`() {
        val justFresh = telemetryOf(currentAgo = RouteStartGates.MAX_CURRENT_ITEM_AGE - 1.milliseconds)
        telemetry.value = mapOf(SYSTEM to justFresh)

        val result = startRoutes().routeTo(SYSTEM)

        result shouldBeEqualTo CommandRoute.Open(VEHICLE_ADDRESS)
    }

    @Test
    fun `GIVEN every gate open but a read 1 min old WHEN asked what would refuse a start THEN nothing`() {
        read.value = MissionRead.Read(KEY, ROUTE_ON_BOARD, clock.markNow() - 60.seconds)

        val result = gates.refusalNow(KEY, ROUTE, STARTS_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a read running, failed or not asked for WHEN asked what would refuse a start THEN only the last`() {
        val reads = listOf(
            UnknownReason.Reading,
            UnknownReason.Failed(ReadFailure.NoAnswer),
            UnknownReason.NotRead,
            UnknownReason.Uploading,
        )

        val result = reads.map {
            read.value = MissionRead.Unknown(it)
            gates.refusalNow(KEY, ROUTE, STARTS_ACKNOWLEDGEMENTS)
        }

        result shouldBeEqualTo
            listOf(null, null, NotSentReason.MissionReadMissing, NotSentReason.MissionReadMissing)
    }

    @Test
    fun `GIVEN an old read of another mission WHEN asked what would refuse a start THEN it differs`() {
        read.value = MissionRead.Read(KEY, VehicleMission.Items(emptyList()), clock.markNow() - 60.seconds)

        val result = gates.refusalNow(KEY, ROUTE, STARTS_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo
            NotSentReason.MissionDiffers(listOf(MissionDifference.ItemCount(route = 3, vehicle = 0)))
    }

    @Test
    fun `GIVEN each other gate closed alone WHEN asked what would refuse a start THEN says it as the start would`() {
        val closing = listOf(
            { currentKey = null } to { currentKey = KEY },
            { vehicles.value = mapOf(SYSTEM to vehicle(armed = false)) } to
                { vehicles.value = mapOf(SYSTEM to vehicle(armed = true)) },
            { vehicles.value = emptyMap() } to { vehicles.value = mapOf(SYSTEM to vehicle(armed = true)) },
            { telemetry.value = mapOf(SYSTEM to telemetryOf(landed = LandedState.IN_AIR)) } to
                { telemetry.value = mapOf(SYSTEM to telemetryOf()) },
            { telemetry.value = mapOf(SYSTEM to telemetryOf().copy(home = null)) } to
                { telemetry.value = mapOf(SYSTEM to telemetryOf()) },
            { telemetry.value = mapOf(SYSTEM to telemetryOf().copy(missionCurrent = null)) } to
                { telemetry.value = mapOf(SYSTEM to telemetryOf()) },
            { preflightRefusal = UNACKNOWLEDGED } to { preflightRefusal = null },
            { telemetry.value = mapOf(SYSTEM to telemetryOf(currentSeq = 2)) } to
                { telemetry.value = mapOf(SYSTEM to telemetryOf()) },
        )

        val result = closing.map { (close, open) ->
            close()
            gates.refusalNow(KEY, ROUTE, STARTS_ACKNOWLEDGEMENTS).also { open() }
        }

        result shouldBeEqualTo listOf(
            NotSentReason.KeyChanged,
            NotSentReason.NotArmed,
            NotSentReason.VehicleStateStale,
            NotSentReason.NotLanded,
            NotSentReason.RouteNotValidNow(RouteVerdict.NotJudged(NotJudgedReason.NO_HOME)),
            NotSentReason.MissionCurrentStale,
            UNACKNOWLEDGED,
            NotSentReason.NotAtFirstItem(seq = 2),
        )
    }

    private fun startRoutes() = gates.routesFor(KEY, ROUTE, STARTS_ACKNOWLEDGEMENTS)

    private fun telemetryOf(
        home: Home = HOME,
        landed: LandedState = LandedState.ON_GROUND,
        altitudeAboveHome: Double = 0.0,
        currentSeq: Int = 1,
        currentAgo: Duration = Duration.ZERO,
    ) = Telemetry(
        origin = DataOrigin.LIVE,
        home = Timed(home, clock.markNow()),
        landed = Timed(landed, clock.markNow()),
        position = Timed(positionAt(altitudeAboveHome), clock.markNow()),
        missionCurrent = Timed(
            MissionCurrentItem(currentSeq, total = 3, active = false),
            clock.markNow() - currentAgo,
        ),
    )

    private fun vehicle(armed: Boolean, heardAgo: Duration = Duration.ZERO) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, LOITER, armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = clock.markNow() - heardAgo,
        origin = DataOrigin.LIVE,
    )

    private fun positionAt(altitudeAboveHome: Double) = GlobalPosition(
        latitude = HOME.latitude,
        longitude = HOME.longitude,
        altitudeMsl = HOME.altitudeMsl + altitudeAboveHome,
        altitudeAboveHome = altitudeAboveHome,
        velocityNorth = 0.0,
        velocityEast = 0.0,
        velocityDown = 0.0,
        heading = null,
    )

    private companion object {
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_555)
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
        val LOITER = FlightMode.Named("Loiter")
        const val FIFTY_METRES_NORTH = 0.00045
        const val ONE_KILOMETRE_SOUTH = 0.009
        const val TWO_METRES = 2.0
        val WAYPOINT = RouteItem.Waypoint(
            latitude = HOME.latitude + FIFTY_METRES_NORTH,
            longitude = HOME.longitude,
            altitudeMetres = 20.0,
            holdSeconds = 0.0,
        )
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), WAYPOINT, RouteItem.ReturnToLaunch))
        val TAKE_OFF = VehicleItem.Known(ROUTE.items[0])
        val RTL = VehicleItem.Known(RouteItem.ReturnToLaunch)
        val ROUTE_ON_BOARD = VehicleMission.Items(listOf(TAKE_OFF, VehicleItem.Known(WAYPOINT), RTL))
        val STARTS_ACKNOWLEDGEMENTS = PreflightAcknowledgements()
        val RED_ITEM = PreflightItem(PreflightKind.BATTERY_LIMITS, PreflightColour.RED, PreflightReason.LimitsNotRead)
        val UNACKNOWLEDGED = NotSentReason.PreflightUnacknowledged(
            listOf(PreflightItem(PreflightKind.BATTERY_LIMITS, PreflightColour.AMBER, PreflightReason.LimitsNotRead)),
        )
    }
}
