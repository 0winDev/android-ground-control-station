package com.owindev.gcs.feature.hud

import app.cash.turbine.testIn
import app.cash.turbine.turbineScope
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.preflight.PreflightCheck
import com.owindev.gcs.core.domain.preflight.PreflightColour
import com.owindev.gcs.core.domain.preflight.PreflightItem
import com.owindev.gcs.core.domain.preflight.PreflightKind
import com.owindev.gcs.core.domain.preflight.PreflightReason
import com.owindev.gcs.core.domain.preflight.PreflightRepository
import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.telemetry.GroundPositionRule
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.LandedState
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.time.DeviceClock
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
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingCommand
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.TakeOffAltitudeRule
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import com.owindev.gcs.core.testing.MainDispatcherExtension
import com.owindev.gcs.core.testing.coVerifyNever
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotBeEqualTo
import org.amshove.kluent.shouldNotBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** Why the flight screen says the route cannot start: its own holds, then what the command service answers. */
@Tag("REQ-060")
class HudRouteStartTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val pending = MutableStateFlow<PendingCommand?>(null)
    private val upload = MutableStateFlow<UploadState?>(null)
    private val named = MutableStateFlow(FlightRoute(ROUTE, RouteName.of(NAME)))
    private var flightRoutes: Flow<FlightRoute> = named
    private val route = MutableStateFlow<VehicleRoute?>(null)
    private val vehicles = MutableStateFlow<Map<SystemId, Vehicle>>(emptyMap())
    private val activeTelemetry = MutableStateFlow<Telemetry?>(null)
    private var check = PreflightCheck(items = emptyList(), connection = 4)
    private var refusal: NotSentReason? = null
    private val commandRepository: CommandRepository = mockk()
    private val routeRepository: CommandRouteRepository = mockk()
    private val vehicleRepository: VehicleRepository = mockk()
    private val telemetryRepository: TelemetryRepository = mockk()
    private val preflightRepository: PreflightRepository = mockk()
    private val uploads: RouteUploadRepository = mockk()
    private val flightRouteSource: FlightRouteSource = mockk()

    private lateinit var viewModel: HudCommandsViewModel

    @BeforeEach
    fun setUp() {
        every { commandRepository.commandKey } returns commandKey
        every { commandRepository.pending } returns pending
        every { commandRepository.startRefusalNow(KEY, ROUTE, PreflightAcknowledgements()) } answers { refusal }
        every { routeRepository.route } returns route
        every { vehicleRepository.vehicles } returns vehicles
        every { telemetryRepository.activeTelemetry } returns activeTelemetry
        every { preflightRepository.checkFor(any()) } answers { check }
        every { uploads.state } returns upload
        every { flightRouteSource.flightRoute } answers { flightRoutes }
        vehicles.value = mapOf(SYSTEM to vehicle(armed = true))
        viewModel = viewModel()
    }

    @Test
    fun `GIVEN a start the command service would refuse WHEN observing THEN says which route, where and why`() =
        runTest {
            turbineScope {
                refusal = NotSentReason.NotArmed

                val result = viewModel.state.testIn(backgroundScope)

                result.expectMostRecentItem().startOffer shouldBeEqualTo
                    StartOffer(NAME, systemId = 1, StartHold.NotSent(NotSentReason.NotArmed, otherPending = false))
            }
        }

    @Test
    fun `GIVEN a start nothing refuses WHEN observing THEN it is offered and nothing is sent`() = runTest {
        turbineScope {
            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer shouldBeEqualTo StartOffer(NAME, systemId = 1, hold = null)
            coVerifyNever {
                commandRepository.startRoute(any(), any(), any(), any())
            }
        }
    }

    @Test
    fun `GIVEN a gate that closes with nothing arriving WHEN 0,25 s pass THEN the reason shows`() = runTest {
        turbineScope {
            val states = viewModel.state.testIn(backgroundScope)
            refusal = NotSentReason.MissionCurrentStale

            mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECKED)
            val result = states.expectMostRecentItem()

            result.startOffer?.hold shouldBeEqualTo
                StartHold.NotSent(NotSentReason.MissionCurrentStale, otherPending = false)
        }
    }

    @Test
    fun `GIVEN another command pending WHEN the start is refused as busy THEN says a command waits`() = runTest {
        turbineScope {
            refusal = NotSentReason.Busy
            pending.value = PendingCommand(SYSTEM, VehicleCommand.ARM, PendingState.Waiting(attempt = 1))

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer?.hold shouldBeEqualTo
                StartHold.NotSent(NotSentReason.Busy, otherPending = true)
        }
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload that may have left this vehicle an incomplete mission WHEN observing THEN it holds first`() =
        runTest {
            turbineScope {
                upload.value = PARTIAL
                refusal = NotSentReason.NotArmed

                val result = viewModel.state.testIn(backgroundScope)

                result.expectMostRecentItem().startOffer?.hold shouldBeEqualTo StartHold.IncompleteMission
            }
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an incomplete mission on another vehicle WHEN observing THEN it holds nothing here`() = runTest {
        turbineScope {
            upload.value = PARTIAL.copy(key = CommandKey(SystemId(2), connection = 1))

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer?.hold shouldBeEqualTo null
        }
    }

    @Test
    fun `GIVEN a route with no name WHEN observing THEN asks for one`() = runTest {
        turbineScope {
            named.value = FlightRoute(ROUTE, name = null)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer shouldBeEqualTo
                StartOffer(name = null, systemId = 1, StartHold.Unnamed)
        }
    }

    @Test
    fun `GIVEN a route with no waypoint WHEN observing THEN there is no route to speak of`() = runTest {
        turbineScope {
            named.value = FlightRoute(RouteEditing.newRoute(), RouteName.of(NAME))

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer shouldBeEqualTo null
        }
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a route that never comes WHEN observing THEN RTL and land are offered all the same`() = runTest {
        turbineScope {
            flightRoutes = MutableSharedFlow()

            val result = viewModel().state.testIn(backgroundScope)

            result.expectMostRecentItem().bar.shouldNotBeNull()
        }
    }

    @Test
    fun `GIVEN a vehicle that says it is off the ground WHEN observing THEN the refusal knows it, never by default`() =
        runTest {
            turbineScope {
                refusal = NotSentReason.NotLanded
                val landed = listOf(LandedState.IN_AIR, LandedState.ON_GROUND, LandedState.UNKNOWN, null)

                val result = landed.map { state ->
                    activeTelemetry.value = Telemetry(DataOrigin.LIVE, landed = state?.let { Timed(it, markNow()) })
                    viewModel().state.testIn(backgroundScope).expectMostRecentItem().startOffer?.airborne
                }

                result shouldBeEqualTo listOf(true, false, false, false)
            }
        }

    @Test
    fun `GIVEN the route flown in the air WHEN its fresh progress shows THEN any refusal gives way`() {
        val refusals = listOf(refusedFor(NotSentReason.NotLanded), StartOffer(null, systemId = 1, StartHold.Unnamed))

        val result = refusals.map { it.copy(airborne = true).unlessFlying(PROGRESS) }

        result shouldBeEqualTo listOf(null, null)
    }

    @Test
    fun `GIVEN AUTO on the ground, a stale progress or none WHEN the start is refused THEN its line stays`() {
        val onGround = refusedFor(NotSentReason.NotLanded)
        val airborne = onGround.copy(airborne = true)

        val result = listOf(
            onGround.unlessFlying(PROGRESS),
            airborne.unlessFlying(PROGRESS.copy(staleFor = 2.seconds)),
            airborne.unlessFlying(line = null),
        )

        result shouldBeEqualTo listOf(onGround, airborne, airborne)
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an amber item acknowledged to arm WHEN the arm is accepted THEN the start asks for it again`() =
        runTest {
            turbineScope {
                val asked = mutableListOf<PreflightAcknowledgements>()
                every { commandRepository.startRefusalNow(KEY, ROUTE, capture(asked)) } returns null
                coEvery { commandRepository.arm(KEY, any()) } returns CommandResult.Accepted
                route.value = VehicleRoute(KEY, ADDRESS, heard = mapOf(ADDRESS to markNow()))
                vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
                activeTelemetry.value = Telemetry(DataOrigin.LIVE, landed = Timed(LandedState.ON_GROUND, markNow()))
                check = PreflightCheck(listOf(AMBER), connection = 4)
                val states = viewModel.state.testIn(backgroundScope)
                viewModel.onCommandRequested(VehicleCommand.ARM)
                viewModel.onCautionAcknowledged(AMBER)
                val acknowledged = asked.last()

                viewModel.onCommandConfirmed(ConfirmKey(VehicleCommand.ARM, KEY, altitudeMetres = null))
                val result = asked.last()

                acknowledged shouldNotBeEqualTo PreflightAcknowledgements()
                result shouldBeEqualTo PreflightAcknowledgements()
                states.cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `GIVEN each hold WHEN put in words THEN names the route, the vehicle and the reason`() {
        val refusals = listOf(
            refusedFor(NotSentReason.NotArmed),
            refusedFor(NotSentReason.MissionReadMissing),
            StartOffer(NAME, systemId = 1, StartHold.IncompleteMission),
            StartOffer(name = null, systemId = 1, StartHold.Unnamed),
            StartOffer(NAME, systemId = 1, hold = null),
        )

        val result = refusals.map { it.text() }

        result shouldBeEqualTo listOf(
            TextArg(R.string.hud_start_refused, listOf(1, TextArg(R.string.hud_not_sent_not_armed), NAME)),
            TextArg(R.string.hud_start_refused, listOf(1, TextArg(R.string.hud_start_mission_not_read), NAME)),
            TextArg(R.string.hud_start_refused, listOf(1, TextArg(R.string.hud_start_incomplete_mission), NAME)),
            TextArg(R.string.hud_start_refused_unnamed, listOf(1, TextArg(R.string.hud_start_unnamed))),
            TextArg(R.string.hud_start_ready, listOf(1, NAME)),
        )
    }

    private fun viewModel() = HudCommandsViewModel(
        commands = commandRepository,
        routes = routeRepository,
        vehicles = vehicleRepository,
        telemetry = telemetryRepository,
        preflight = preflightRepository,
        altitudeRule = TakeOffAltitudeRule(),
        flightRoutes = flightRouteSource,
        uploads = uploads,
        deviceClock = DeviceClock(mainDispatcher.testDispatcher.scheduler.timeSource),
        linkLoss = LinkLossRule(),
        landed = LandedRule(),
        groundPosition = GroundPositionRule(),
    )

    private fun markNow() = mainDispatcher.testDispatcher.scheduler.timeSource.markNow()

    private fun refusedFor(reason: NotSentReason) =
        StartOffer(NAME, systemId = 1, StartHold.NotSent(reason, otherPending = false))

    private fun vehicle(armed: Boolean) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, FlightMode.Named("Loiter"), armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = markNow(),
        origin = DataOrigin.LIVE,
    )

    private companion object {
        const val NAME = "North field"
        val ADDRESS = RouteAddress("192.168.1.20", port = 14550)
        val AMBER = PreflightItem(PreflightKind.BATTERY_LIMITS, PreflightColour.AMBER, PreflightReason.LimitsNotRead)
        val RECHECKED = 251.milliseconds
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 4)
        val WAYPOINT = RouteItem.Waypoint(latitude = 40.0, longitude = -3.0, altitudeMetres = 20.0, holdSeconds = 0.0)
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), WAYPOINT, RouteItem.ReturnToLaunch))
        val PROGRESS = FlightRouteLine.Progress(current = 2, total = 3, staleFor = null, replay = false)
        val PARTIAL = UploadState.Ended(
            key = KEY,
            route = ROUTE,
            result = UploadResult.NoAnswer(
                stoppedBy = null,
                vehicleMayHold = OnBoardMission.Partial(routeItems = 1..2, count = 4),
                clear = MissionClear.NoAnswer(stoppedBy = null),
            ),
        )
    }
}
