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
import com.owindev.gcs.core.domain.preflight.PreflightVerdict
import com.owindev.gcs.core.domain.preflight.verdict
import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.FlightRouteSource
import com.owindev.gcs.core.domain.route.Route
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** The start's sheet and slide on an armed vehicle whose one amber item was not acknowledged since the arm. */
@Tag("REQ-060")
class HudRouteStartSlideTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val pending = MutableStateFlow<PendingCommand?>(null)
    private val upload = MutableStateFlow<UploadState?>(null)
    private val flight = MutableStateFlow(FLIGHT)
    private val activeTelemetry = MutableStateFlow<Telemetry?>(null)
    private val vehicles = MutableStateFlow(emptyMap<SystemId, Vehicle>())
    private var otherRefusal: NotSentReason? = null
    private val sent = mutableListOf<Triple<CommandKey, Route, PreflightAcknowledgements>>()
    private var onStart: () -> Unit = {}
    private var lateAnswer: (CommandResult) -> Unit = {}
    private val check = PreflightCheck(listOf(AMBER), connection = 4)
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
        every { commandRepository.startRefusalNow(any(), any(), any()) } answers {
            val unacknowledged = check.verdict(thirdArg()) is PreflightVerdict.NeedsAcknowledgement
            if (unacknowledged) NotSentReason.PreflightUnacknowledged(listOf(AMBER)) else otherRefusal
        }
        startEndsAs(CommandResult.Accepted)
        coEvery { commandRepository.returnToLaunch(KEY) } returns CommandResult.Accepted
        every { routeRepository.route } returns
            MutableStateFlow(VehicleRoute(KEY, ADDRESS, heard = mapOf(ADDRESS to markNow())))
        every { vehicleRepository.vehicles } returns vehicles
        vehicles.value = mapOf(SYSTEM to vehicle(armed = true))
        every { telemetryRepository.activeTelemetry } returns activeTelemetry
        every { preflightRepository.checkFor(any()) } returns check
        every { uploads.state } returns upload
        every { flightRouteSource.flightRoute } returns flight
        viewModel = HudCommandsViewModel(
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
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an amber item after the arm WHEN the start is asked for THEN its checklist, no slide, nothing sent`() =
        runTest {
            turbineScope {
                val states = viewModel.state.testIn(backgroundScope)
                viewModel.onCommandRequested(VehicleCommand.START_ROUTE)

                viewModel.onCommandConfirmed(CONFIRM)
                val result = states.expectMostRecentItem().sheet

                result shouldBeEqualTo CommandSheet(
                    command = VehicleCommand.START_ROUTE,
                    systemId = 1,
                    altitudeMetres = null,
                    key = null,
                    unavailable = CommandUnavailable.CautionsToAcknowledge,
                    checklist = listOf(ChecklistItem(AMBER, acknowledged = false)),
                )
                sent shouldBeEqualTo emptyList()
            }
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN the amber item acknowledged on the start's sheet WHEN slid THEN that route goes, acknowledged`() =
        runTest {
            turbineScope {
                val states = viewModel.state.testIn(backgroundScope)
                openAcknowledged()
                val key = states.expectMostRecentItem().sheet?.key

                viewModel.onCommandConfirmed(CONFIRM)
                val result = states.expectMostRecentItem()

                key shouldBeEqualTo CONFIRM
                sent.map { (on, route, acknowledged) ->
                    Triple(on, route, acknowledged.acknowledged.keys)
                } shouldBeEqualTo
                    listOf(Triple(KEY, ROUTE, setOf(AMBER)))
                result.sheet shouldBeEqualTo null
                result.startOffer?.hold?.toUnavailable() shouldBeEqualTo CommandUnavailable.CautionsToAcknowledge
            }
        }

    @Test
    fun `GIVEN the sheet open WHEN anything the slide confirmed or needs changes first THEN nothing is sent`() =
        runTest {
            turbineScope {
                val states = viewModel.state.testIn(backgroundScope)
                val changes = listOf(
                    { flight.value = FLIGHT.copy(route = OTHER_ROUTE) } to { flight.value = FLIGHT },
                    { flight.value = FLIGHT.copy(name = RouteName.of("South field")) } to { flight.value = FLIGHT },
                    { upload.value = PARTIAL } to { upload.value = null },
                    { otherRefusal = NotSentReason.MissionDiffers(emptyList()) } to { otherRefusal = null },
                    { commandKey.value = null } to { commandKey.value = KEY },
                    { commandKey.value = NEXT_KEY } to { commandKey.value = KEY },
                )

                val result = changes.map { (change, restore) ->
                    openAcknowledged()
                    change()
                    viewModel.onCommandConfirmed(CONFIRM)
                    viewModel.onCommandCancelled()
                    restore()
                    sent.size
                }

                result shouldBeEqualTo List(changes.size) { 0 }
                states.cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `GIVEN a slide for another name WHEN it ends on the open sheet THEN asks to slide again, nothing sent`() =
        runTest {
            turbineScope {
                val states = viewModel.state.testIn(backgroundScope)
                openAcknowledged()

                viewModel.onCommandConfirmed(CONFIRM.copy(flight = FLIGHT.copy(name = RouteName.of("South field"))))
                val result = states.expectMostRecentItem().sheet

                result?.slideAgain shouldBeEqualTo true
                sent shouldBeEqualTo emptyList()
            }
        }

    @Test
    fun `GIVEN a start held by more than the pre-flight check WHEN asked for THEN no sheet opens`() = runTest {
        turbineScope {
            val states = viewModel.state.testIn(backgroundScope)
            upload.value = PARTIAL

            viewModel.onCommandRequested(VehicleCommand.START_ROUTE)
            val result = states.expectMostRecentItem()

            result.sheet shouldBeEqualTo null
            result.startOffer?.opensSheet shouldBeEqualTo false
        }
    }

    @Test
    fun `GIVEN the sheet open WHEN a gate closes THEN it stays with the reason, and goes once in the air`() = runTest {
        turbineScope {
            val states = viewModel.state.testIn(backgroundScope)
            openAcknowledged()
            otherRefusal = NotSentReason.MissionDiffers(emptyList())
            mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECKED)
            val held = states.expectMostRecentItem().sheet
            activeTelemetry.value = Telemetry(DataOrigin.LIVE, landed = Timed(LandedState.IN_AIR, markNow()))

            val result = states.expectMostRecentItem().sheet

            held?.key shouldBeEqualTo null
            held?.unavailable shouldBeEqualTo CommandUnavailable.StartHeld(
                StartHold.NotSent(NotSentReason.MissionDiffers(emptyList()), otherPending = false),
            )
            result shouldBeEqualTo null
        }
    }

    @Test
    fun `GIVEN the sheet open WHEN the editor's route changes THEN it closes within 0,25 s`() = runTest {
        turbineScope {
            val states = viewModel.state.testIn(backgroundScope)
            openAcknowledged()

            flight.value = FLIGHT.copy(route = OTHER_ROUTE)
            mainDispatcher.testDispatcher.scheduler.advanceTimeBy(RECHECKED)
            val result = states.expectMostRecentItem().sheet

            result shouldBeEqualTo null
        }
    }

    @Test
    fun `GIVEN nothing held WHEN the vehicle is on the ground or in the air THEN only on the ground can it start`() {
        val acknowledged = PreflightAcknowledgements().acknowledge(AMBER, check, markNow())
        val judge = StartJudge(
            flight,
            commandRepository,
            uploads,
            telemetryRepository,
            MutableStateFlow(acknowledged),
        )

        val result = listOf(LandedState.ON_GROUND, LandedState.IN_AIR).map {
            activeTelemetry.value = Telemetry(DataOrigin.LIVE, landed = Timed(it, markNow()))
            judge.canStart(FLIGHT) to judge.now()?.opensSheet
        }

        result shouldBeEqualTo listOf(true to true, false to false)
    }

    @Test
    fun `GIVEN a start being prepared WHEN observing THEN its own line speaks, not why it could not start`() = runTest {
        turbineScope {
            pending.value = PendingCommand(SYSTEM, VehicleCommand.START_ROUTE, PendingState.Preparing)

            val result = viewModel.state.testIn(backgroundScope)

            result.expectMostRecentItem().startOffer shouldBeEqualTo null
        }
    }

    @Test
    fun `GIVEN a start without answer WHEN a late one comes THEN it shows, dismissed or not, and nothing is sent`() =
        runTest {
            turbineScope {
                startEndsAs(NO_ANSWER)
                val states = viewModel.state.testIn(backgroundScope)
                startNow()
                val unanswered = states.expectMostRecentItem().feedback?.text()
                lateAnswer(CommandResult.AcceptedLate)
                val over = states.expectMostRecentItem().feedback?.text()
                viewModel.onFeedbackDismissed()
                states.expectMostRecentItem()

                lateAnswer(CommandResult.AcceptedLate)
                val result = states.expectMostRecentItem().feedback?.text()

                listOf(unanswered, over, result) shouldBeEqualTo listOf(
                    R.string.hud_command_start_no_answer,
                    R.string.hud_command_accepted_late,
                    R.string.hud_command_accepted_late,
                )
                sent.size shouldBeEqualTo 1
            }
        }

    @Test
    fun `GIVEN an RTL after a start without answer WHEN the start's late one comes THEN the RTL's result stays`() =
        runTest {
            turbineScope {
                startEndsAs(NO_ANSWER)
                val states = viewModel.state.testIn(backgroundScope)
                startNow()
                viewModel.onCommandRequested(VehicleCommand.RETURN_TO_LAUNCH)
                viewModel.onCommandConfirmed(ConfirmKey(VehicleCommand.RETURN_TO_LAUNCH, KEY, altitudeMetres = null))

                lateAnswer(CommandResult.AcceptedLate)
                val result = states.expectMostRecentItem().feedback

                result?.command shouldBeEqualTo VehicleCommand.RETURN_TO_LAUNCH
            }
        }

    @Test
    fun `GIVEN a late answer behind an RTL WHEN the RTL is refused THEN the start's line comes back with it`() =
        runTest {
            turbineScope {
                startEndsAs(NO_ANSWER)
                coEvery { commandRepository.returnToLaunch(KEY) } coAnswers {
                    lateAnswer(CommandResult.AcceptedLate)
                    CommandResult.NotSent(NotSentReason.Busy)
                }
                val states = viewModel.state.testIn(backgroundScope)
                startNow()
                viewModel.onCommandRequested(VehicleCommand.RETURN_TO_LAUNCH)

                viewModel.onCommandConfirmed(ConfirmKey(VehicleCommand.RETURN_TO_LAUNCH, KEY, altitudeMetres = null))
                val result = states.expectMostRecentItem()

                result.feedback?.text() shouldBeEqualTo R.string.hud_command_accepted_late
                result.refusal?.command shouldBeEqualTo VehicleCommand.RETURN_TO_LAUNCH
            }
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an amber item acknowledged while disarmed WHEN it arms with no answer of ours THEN asked for again`() =
        runTest {
            turbineScope {
                vehicles.value = mapOf(SYSTEM to vehicle(armed = false))
                activeTelemetry.value = Telemetry(DataOrigin.LIVE, landed = Timed(LandedState.ON_GROUND, markNow()))
                val states = viewModel.state.testIn(backgroundScope)
                viewModel.onCommandRequested(VehicleCommand.ARM)
                viewModel.onCautionAcknowledged(AMBER)
                val before = states.expectMostRecentItem().sheet?.checklist

                vehicles.value = mapOf(SYSTEM to vehicle(armed = true))
                viewModel.onCommandRequested(VehicleCommand.START_ROUTE)
                val result = states.expectMostRecentItem().sheet?.checklist

                before shouldBeEqualTo listOf(ChecklistItem(AMBER, acknowledged = true))
                result shouldBeEqualTo listOf(ChecklistItem(AMBER, acknowledged = false))
            }
        }

    @Test
    fun `GIVEN the key changed under a confirmed start WHEN refused THEN the sheet asks to slide again on the new`() =
        runTest {
            turbineScope {
                startEndsAs(CommandResult.NotSent(NotSentReason.KeyChanged))
                val states = viewModel.state.testIn(backgroundScope)
                openAcknowledged()
                onStart = { commandKey.value = NEXT_KEY }

                viewModel.onCommandConfirmed(CONFIRM)
                val result = states.expectMostRecentItem().sheet

                result?.slideAgain shouldBeEqualTo true
                result?.key shouldBeEqualTo CONFIRM.copy(commandKey = NEXT_KEY)
            }
        }

    @Test
    fun `GIVEN a start accepted by a vehicle not shown armed WHEN put in words THEN an emergency of its own`() {
        val command = VehicleCommand.START_ROUTE

        val result = messageOf(command, CommandResult.AcceptedNotArmed, otherPending = false)

        result shouldBeEqualTo CommandMessage(
            R.string.hud_command_accepted_not_armed,
            listOf(TextArg(R.string.hud_command_start_route)),
            CommandMessage.Level.EMERGENCY,
        )
    }

    @Test
    fun `GIVEN the sheet cancelled WHEN its slide arrives a frame later THEN nothing is sent`() = runTest {
        turbineScope {
            val states = viewModel.state.testIn(backgroundScope)
            openAcknowledged()
            viewModel.onCommandCancelled()

            viewModel.onCommandConfirmed(CONFIRM)

            coVerifyNever {
                commandRepository.startRoute(any(), any(), any(), any())
            }
            states.cancelAndIgnoreRemainingEvents()
        }
    }

    private fun openAcknowledged() {
        viewModel.onCommandRequested(VehicleCommand.START_ROUTE)
        viewModel.onCautionAcknowledged(AMBER)
    }

    private fun startNow() {
        openAcknowledged()
        viewModel.onCommandConfirmed(CONFIRM)
    }

    private fun startEndsAs(result: CommandResult) {
        coEvery { commandRepository.startRoute(any(), any(), any(), any()) } answers {
            sent += Triple(firstArg(), secondArg(), thirdArg())
            lateAnswer = arg(LATE_ANSWER)
            onStart()
            result
        }
    }

    private fun CommandFeedback.text(): Int? = (status as? CommandStatus.Ended)?.message?.text

    private fun markNow() = mainDispatcher.testDispatcher.scheduler.timeSource.markNow()

    private fun vehicle(armed: Boolean) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, FlightMode.Named("Stabilize"), armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = markNow(),
        origin = DataOrigin.LIVE,
    )

    private companion object {
        /** `startRoute`'s fourth parameter; the last argument of a suspend call is its continuation. */
        const val LATE_ANSWER = 3
        val RECHECKED = 251.milliseconds
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 4)
        val NEXT_KEY = CommandKey(SYSTEM, connection = 5)
        val ADDRESS = RouteAddress("192.168.1.20", port = 14550)
        val AMBER = PreflightItem(PreflightKind.BATTERY_LIMITS, PreflightColour.AMBER, PreflightReason.LimitsNotRead)
        val WAYPOINT = RouteItem.Waypoint(latitude = 40.0, longitude = -3.0, altitudeMetres = 20.0, holdSeconds = 0.0)
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), WAYPOINT, RouteItem.ReturnToLaunch))
        val OTHER_ROUTE = Route(
            listOf(RouteItem.TakeOff(altitudeMetres = 12.0), WAYPOINT, RouteItem.ReturnToLaunch),
        )
        val FLIGHT = FlightRoute(ROUTE, RouteName.of("North field"))
        val CONFIRM = ConfirmKey(VehicleCommand.START_ROUTE, KEY, altitudeMetres = null, FLIGHT)
        val NO_ANSWER = CommandResult.NoAnswer(attempts = 1, startedByVehicle = false, retriesStopped = null)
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
