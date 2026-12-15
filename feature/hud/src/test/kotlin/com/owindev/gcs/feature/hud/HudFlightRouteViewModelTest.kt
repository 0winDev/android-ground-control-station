package com.owindev.gcs.feature.hud

import app.cash.turbine.testIn
import app.cash.turbine.turbineScope
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.FlightRouteJudge
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteProgressRule
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@Tag("REQ-058")
@Tag("REQ-060")
class HudFlightRouteViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val clock = TestTimeSource()
    private val flightRoute = MutableStateFlow(FlightRoute(ROUTE, name = null))
    private val flightRouteSource: FlightRouteSource = mockk()
    private val activeSystemId = MutableStateFlow<SystemId?>(SystemId(1))
    private val vehicles = MutableStateFlow<Map<SystemId, Vehicle>>(emptyMap())
    private val vehicleRepository: VehicleRepository = mockk()
    private val activeTelemetry = MutableStateFlow<Telemetry?>(null)
    private val telemetryRepository: TelemetryRepository = mockk()
    private val missionRead = MutableStateFlow<MissionRead>(MissionRead.Unknown(UnknownReason.NotRead))
    private val missionReads: MissionReadRepository = mockk()
    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val commands: CommandRepository = mockk()

    private lateinit var viewModel: HudFlightRouteViewModel

    @BeforeEach
    fun setUp() {
        every { flightRouteSource.flightRoute } returns flightRoute
        every { vehicleRepository.activeSystemId } returns activeSystemId
        every { vehicleRepository.vehicles } returns vehicles
        every { telemetryRepository.activeTelemetry } returns activeTelemetry
        every { missionReads.read } returns missionRead
        every { commands.commandKey } returns commandKey
        viewModel = HudFlightRouteViewModel(
            flightRoutes = flightRouteSource,
            vehicles = vehicleRepository,
            telemetryRepository = telemetryRepository,
            reads = missionReads,
            commands = commands,
            judge = FlightRouteJudge(MissionComparator(), RouteProgressRule(), LinkLossRule()),
        )
    }

    @Test
    fun `GIVEN a live vehicle whose mission is not read WHEN observing THEN says it is not read`() = runTest {
        turbineScope {
            hear(DataOrigin.LIVE)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem() shouldBeEqualTo FlightRouteLine.NotRead(failed = false)
        }
    }

    @Test
    fun `GIVEN a route with no waypoint WHEN observing THEN says nothing of it`() = runTest {
        turbineScope {
            hear(DataOrigin.LIVE)
            flightRoute.value = FlightRoute(Route(listOf(RouteItem.TakeOff(altitudeMetres = 20.0))), name = null)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().shouldBeNull()
        }
    }

    @Test
    fun `GIVEN a mission read equal to the route and flown WHEN observing THEN shows the item of its total`() =
        runTest {
            turbineScope {
                hear(DataOrigin.LIVE)
                missionRead.value = MissionRead.Read(
                    key = KEY,
                    mission = VehicleMission.Items(ROUTE.items.map(VehicleItem::Known)),
                    startedAt = clock.markNow(),
                )
                activeTelemetry.value = missionCurrent(DataOrigin.LIVE, seq = 2, total = ROUTE.items.size)

                val result = viewModel.state.testIn(backgroundScope)

                result.expectMostRecentItem() shouldBeEqualTo
                    FlightRouteLine.Progress(current = 2, total = ROUTE.items.size, staleFor = null, replay = false)
            }
        }

    @Test
    fun `GIVEN a replay without a total WHEN observing THEN shows its item as a replay's`() = runTest {
        turbineScope {
            hear(DataOrigin.REPLAY)
            commandKey.value = null
            activeTelemetry.value = missionCurrent(DataOrigin.REPLAY, seq = 3, total = null)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem() shouldBeEqualTo
                FlightRouteLine.Progress(current = 3, total = null, staleFor = null, replay = true)
        }
    }

    @Test
    fun `GIVEN a vehicle never heard WHEN observing THEN says nothing`() = runTest {
        turbineScope {
            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().shouldBeNull()
        }
    }

    @Test
    fun `GIVEN a progress shown WHEN nothing arrives and it grows old THEN it turns stale with its age`() = runTest {
        turbineScope {
            hear(DataOrigin.LIVE)
            readMatching()
            activeTelemetry.value = missionCurrent(DataOrigin.LIVE, seq = 2, total = ROUTE.items.size)
            val states = viewModel.state.testIn(backgroundScope)
            states.expectMostRecentItem()

            clock += STALE_AGE
            mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECK_PASSED)
            val result = states.expectMostRecentItem()

            result shouldBeEqualTo FlightRouteLine.Progress(
                current = 2,
                total = ROUTE.items.size,
                staleFor = 3.seconds,
                replay = false,
            )
        }
    }

    @Test
    fun `GIVEN a link lost and heard again with nothing else changing WHEN observing THEN the line follows it`() =
        runTest {
            turbineScope {
                hear(DataOrigin.LIVE)
                val states = viewModel.state.testIn(backgroundScope)
                states.expectMostRecentItem() shouldBeEqualTo FlightRouteLine.NotRead(failed = false)

                clock += LinkLossRule().timeout
                mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECK_PASSED)
                val lost = states.expectMostRecentItem()
                hear(DataOrigin.LIVE)
                mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECK_PASSED)
                val heardAgain = states.expectMostRecentItem()

                lost.shouldBeNull()
                heardAgain shouldBeEqualTo FlightRouteLine.NotRead(failed = false)
            }
        }

    @Test
    fun `GIVEN a mission read that differs WHEN observing THEN says it differs, and nothing once it matches`() =
        runTest {
            turbineScope {
                hear(DataOrigin.LIVE)
                readMatching(Route(ROUTE.items.dropLast(1)))
                val states = viewModel.state.testIn(backgroundScope)
                val differs = states.expectMostRecentItem()

                readMatching()
                val matches = states.expectMostRecentItem()

                differs shouldBeEqualTo FlightRouteLine.Differs
                matches.shouldBeNull()
            }
        }

    @Test
    fun `GIVEN a replay with a local route WHEN observing THEN no caution about the route is shown`() = runTest {
        turbineScope {
            hear(DataOrigin.REPLAY)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().shouldBeNull()
        }
    }

    private fun readMatching(route: Route = ROUTE) {
        missionRead.value = MissionRead.Read(
            key = KEY,
            mission = VehicleMission.Items(route.items.map(VehicleItem::Known)),
            startedAt = clock.markNow(),
        )
    }

    private fun hear(origin: DataOrigin) {
        val id = SystemId(1)
        val state = VehicleState(id, VehicleType.COPTER, FlightMode.Named("Auto"), armed = true)
        vehicles.value = mapOf(id to Vehicle(state, VehicleLink.CONNECTED, clock.markNow(), origin))
    }

    private fun missionCurrent(origin: DataOrigin, seq: Int, total: Int?) = Telemetry(
        origin = origin,
        missionCurrent = Timed(MissionCurrentItem(seq, total, active = true), clock.markNow()),
    )
}

private val STALE_AGE = 2.seconds

private val RECHECK_PASSED = 300.milliseconds

private val KEY = CommandKey(SystemId(1), connection = 3)

private val ROUTE = Route(
    listOf(
        RouteItem.TakeOff(altitudeMetres = 20.0),
        RouteItem.Waypoint(latitude = -35.3632, longitude = 149.1652, altitudeMetres = 20.0, holdSeconds = 0.0),
        RouteItem.ReturnToLaunch,
    ),
)
