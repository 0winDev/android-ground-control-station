package com.owindev.gcs.data.vehicle.command

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.link.UplinkHealth
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.preflight.PreflightColour
import com.owindev.gcs.core.domain.preflight.PreflightItem
import com.owindev.gcs.core.domain.preflight.PreflightKind
import com.owindev.gcs.core.domain.preflight.PreflightReason
import com.owindev.gcs.core.domain.telemetry.GroundPositionRule
import com.owindev.gcs.core.domain.telemetry.LandedRule
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TrailRule
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.PendingCommand
import com.owindev.gcs.core.domain.vehicle.command.PendingState
import com.owindev.gcs.core.domain.vehicle.command.Rejection
import com.owindev.gcs.core.domain.vehicle.command.TakeOffAltitudeRule
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandLong
import com.owindev.gcs.core.testing.verifyNever
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.REPLAY_SESSION
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotBeNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * The command service in virtual time, with a mocked sender and a hand-fed link: the "vehicle" answers a COMMAND_LONG
 * by putting a COMMAND_ACK on the session's messages 50 ms later, from its autopilot (1/1) to this GCS (255/190).
 * Command IDs and MAV_RESULT values come from `common.xml` (mavlink/mavlink master), ArduCopter's GUIDED (4) from its
 * `FLTMODE1` documentation. An attempt waits 1.5 s, so an unanswered RTL ends at 4.5 s; the tests act well away from
 * those edges. The vehicle is armed in Loiter unless a test changes it, as its HEARTBEATs would; a take off test has it
 * stream its landed state and position, on the ground at home unless the test changes them.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-042")
// Every command shares this hand-fed link and vehicle; split it when a command brings its own harness.
@Suppress("LargeClass")
class DefaultCommandRepositoryTest {

    private val testScope = TestScope()
    private val sender: GcsMessageSender = mockk()
    private val session: LinkSession = mockk()
    private val messages = MutableSharedFlow<ReceivedMessage>()
    private val sessions = MutableStateFlow(FIRST_SESSION)
    private val sent = mutableListOf<CommandLong>()
    private var route: CommandRoute = OPEN_ROUTE
    private val uplink = DefaultUplinkRepository(testScope.testScheduler.timeSource)
    private var currentKey: CommandKey? = KEY
    private val keyedRoutes = object : CommandKeys {
        override val commandKey = MutableStateFlow<CommandKey?>(KEY)

        override val currentKey: CommandKey?
            get() = this@DefaultCommandRepositoryTest.currentKey

        override fun routeTo(systemId: SystemId): CommandRoute = route
    }
    private val vehicleRepository: VehicleRepository = mockk()
    private val routeStart: RouteStart = mockk()
    private val vehicles = MutableStateFlow(mapOf(SYSTEM to vehicle(LOITER, armed = true)))
    private val telemetryStore = TelemetryStore(TrailRule(StalenessRule()), ActiveVehicle())
    private var landedState = MAV_LANDED_STATE_ON_GROUND
    private var relativeAltMillimetres = 0
    private var vzCentimetresPerSecond = 0
    private var armRefusal: (PreflightAcknowledgements) -> NotSentReason? = { null }
    private var takeOffRefusal: () -> NotSentReason? = { null }
    private var vetoAsked = 0
    private val veto = object : PreflightVeto {
        override fun refusalToArm(systemId: SystemId, acknowledged: PreflightAcknowledgements): NotSentReason? {
            vetoAsked++
            return armRefusal(acknowledged)
        }

        override fun refusalToTakeOff(systemId: SystemId): NotSentReason? {
            vetoAsked++
            return takeOffRefusal()
        }
    }

    private lateinit var repository: DefaultCommandRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { session.messages } returns messages
        every { session.session } returns sessions
        every { vehicleRepository.vehicles } returns vehicles
        every { routeStart.readMission() } just runs
        uplink.answersFrom(VEHICLE_ADDRESS)
        val exchange =
            CommandExchange(sender, session, uplink) { route }
        repository = DefaultCommandRepository(
            exchange = exchange,
            takeOff = TakeOffSequence(
                exchange = exchange,
                vehicles = vehicleRepository,
                routes = { route },
                telemetry = telemetryStore,
                landedRule = LandedRule(),
                groundRule = GroundPositionRule(),
                preflight = veto,
            ),
            routeStart = routeStart,
            altitudeRule = TakeOffAltitudeRule(),
            routes = keyedRoutes,
            preflight = veto,
            scope = testScope.backgroundScope,
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN each command WHEN sent THEN it goes once to the autopilot as common xml defines it`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result =
                listOf(
                    repository.arm(KEY, NO_ACKNOWLEDGEMENTS),
                    repository.returnToLaunch(KEY),
                    repository.land(KEY),
                )

            result shouldBeEqualTo List(3) { CommandResult.Accepted }
            sent shouldBeEqualTo listOf(
                commandLong(MAV_CMD_COMPONENT_ARM_DISARM, param1 = 1f),
                commandLong(MAV_CMD_NAV_RETURN_TO_LAUNCH),
                commandLong(MAV_CMD_NAV_LAND),
            )
        }

    @ParameterizedTest
    @ValueSource(ints = [1, 2])
    fun `GIVEN the vehicle answers only a later attempt WHEN sending an RTL THEN it is re-sent until accepted`(
        answeredConfirmation: Int,
    ) = testScope.runTest {
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED).takeIf { command.confirmation == answeredConfirmation } }

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.Accepted
        sent.map { it.confirmation } shouldBeEqualTo (0..answeredConfirmation).toList()
    }

    @Test
    fun `GIVEN the vehicle never answers WHEN sending an RTL THEN three attempts and no answer at 4,5 s`() =
        testScope.runTest {
            vehicleAnswers { null }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 3)
            sent.map { it.confirmation } shouldBeEqualTo listOf(0, 1, 2)
            currentTime shouldBeEqualTo THREE_ATTEMPTS
        }

    @Test
    fun `GIVEN the vehicle never answers WHEN arming THEN it is sent once and never again`() = testScope.runTest {
        vehicleAnswers { null }

        val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
        delay(LONG_AFTER)

        result shouldBeEqualTo noAnswer(attempts = 1)
        sent shouldBeEqualTo listOf(commandLong(MAV_CMD_COMPONENT_ARM_DISARM, param1 = 1f))
    }

    @Test
    fun `GIVEN the vehicle denies an RTL WHEN sending it THEN it is rejected and never re-sent`() = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_DENIED) }

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.Rejected(Rejection.DENIED, reason = null)
        sent.size shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN the vehicle starts and then accepts WHEN sending an RTL THEN pending shows its progress`() =
        testScope.runTest {
            val states = mutableListOf<PendingCommand?>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.pending.toList(states) }
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_IN_PROGRESS, progress = 40), after = ANSWER_DELAY)
            answerLater(ack(MAV_RESULT_ACCEPTED), after = PAST_TWO_ATTEMPTS)

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo CommandResult.Accepted
            sent.size shouldBeEqualTo 1
            states shouldBeEqualTo listOf(
                null,
                pendingRtl(PendingState.Waiting(attempt = 1)),
                pendingRtl(PendingState.InProgress(percent = 40)),
                null,
            )
        }

    @Test
    fun `GIVEN the vehicle starts and falls silent WHEN sending an RTL THEN no answer, started by it, at 10 s`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_IN_PROGRESS).takeIf { command.confirmation == 0 } }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 1, startedByVehicle = true)
            sent.size shouldBeEqualTo 1
            currentTime shouldBeEqualTo ANSWER_DELAY + IN_PROGRESS_TIMEOUT
        }

    @ParameterizedTest
    @ValueSource(
        strings = ["other command", "other system", "other component", "other address", "other target", "old session"],
    )
    fun `GIVEN only a stranger's ACK WHEN sending an RTL THEN it is never taken as the answer`(stranger: String) =
        testScope.runTest {
            vehicleAnswers { strangerAck(stranger) }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 3)
        }

    @Test
    fun `GIVEN an ACK without its target extensions WHEN sending an RTL THEN it is the answer`() = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_ACCEPTED, targetSystem = 0, targetComponent = 0) }

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.Accepted
    }

    @Test
    fun `GIVEN an arm answered after its timeout WHEN arming THEN no answer and the late ACK is only logged`() =
        testScope.runTest {
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_ACCEPTED, MAV_CMD_COMPONENT_ARM_DISARM), after = PAST_ONE_ATTEMPT)

            val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            delay(LONG_AFTER)

            result shouldBeEqualTo noAnswer(attempts = 1)
            verifyOnce {
                Log.w(EXCHANGE_TAG, "ARM to system 1: late answer 0 dropped")
            }
        }

    @Test
    fun `GIVEN an RTL just ended without answer WHEN sending an RTL again THEN it is not sent`() = testScope.runTest {
        vehicleAnswers { null }
        repository.returnToLaunch(KEY)

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
        sent.size shouldBeEqualTo 3
    }

    @Test
    fun `GIVEN an RTL just ended without answer WHEN landing THEN the land is sent at once`() = testScope.runTest {
        vehicleAnswers { command -> acceptsOnlyLand(command) }
        repository.returnToLaunch(KEY)

        val result = repository.land(KEY)

        result shouldBeEqualTo CommandResult.Accepted
        currentTime shouldBeEqualTo THREE_ATTEMPTS + ANSWER_DELAY
    }

    @Test
    fun `GIVEN an RTL ended without answer past its late window WHEN sending an RTL again THEN it is sent`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED).takeIf { sent.size > 3 && command.confirmation == 0 } }
            repository.returnToLaunch(KEY)
            delay(PAST_LATE_WINDOW)

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo CommandResult.Accepted
        }

    @Test
    fun `GIVEN an arm without answer 5 s ago WHEN arming again THEN it is not sent`() = testScope.runTest {
        vehicleAnswers { null }
        repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
        delay(WITHIN_ARM_LATE_WINDOW)

        val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
        sent.size shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN an arm without answer past its 10 s late window WHEN arming again THEN it is sent`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command).takeIf { sent.size == 2 } }
            repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            delay(PAST_ARM_LATE_WINDOW)

            val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
        }

    @Test
    fun `GIVEN an RTL being re-sent WHEN landing THEN the land is sent at once and the RTL is superseded`() =
        testScope.runTest {
            vehicleAnswers { command -> acceptsOnlyLand(command) }
            val rtl = async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }
            delay(DURING_SECOND_ATTEMPT)

            val land = async(start = CoroutineStart.UNDISPATCHED) { repository.land(KEY) }
            val result = listOf(rtl.await(), land.await())
            delay(LONG_AFTER)

            result shouldBeEqualTo listOf(CommandResult.Superseded, CommandResult.Accepted)
            sent.map { it.command to it.confirmation } shouldBeEqualTo listOf(
                MAV_CMD_NAV_RETURN_TO_LAUNCH to 0,
                MAV_CMD_NAV_RETURN_TO_LAUNCH to 1,
                MAV_CMD_NAV_LAND to 0,
            )
        }

    @Test
    fun `GIVEN an RTL superseded by a land WHEN the RTL's late ACK arrives THEN it is not the land's answer`() =
        testScope.runTest {
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_ACCEPTED), after = DURING_SECOND_ATTEMPT + ANSWER_DELAY)
            backgroundScope.launch { repository.returnToLaunch(KEY) }
            delay(DURING_SECOND_ATTEMPT)

            val result = repository.land(KEY)

            result shouldBeEqualTo noAnswer(attempts = 3)
        }

    @Test
    fun `GIVEN an RTL pending WHEN arming THEN the arm is not sent and the RTL goes on`() = testScope.runTest {
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED).takeIf { command.confirmation == 2 } }
        val rtl = async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }
        delay(DURING_SECOND_ATTEMPT)

        val result = listOf(repository.arm(KEY, NO_ACKNOWLEDGEMENTS), rtl.await())

        result shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.Busy), CommandResult.Accepted)
        sent.map { it.command }.distinct() shouldBeEqualTo listOf(MAV_CMD_NAV_RETURN_TO_LAUNCH)
    }

    @Test
    fun `GIVEN an arm pending WHEN sending an RTL THEN the RTL is not sent and the arm goes on`() = testScope.runTest {
        vehicleAnswers { null }
        answerLater(ack(MAV_RESULT_ACCEPTED, MAV_CMD_COMPONENT_ARM_DISARM), after = HALF_AN_ATTEMPT)
        val arm = async(start = CoroutineStart.UNDISPATCHED) { repository.arm(KEY, NO_ACKNOWLEDGEMENTS) }

        val result = listOf(repository.returnToLaunch(KEY), arm.await())

        result shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.Busy), CommandResult.Accepted)
        sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_COMPONENT_ARM_DISARM)
    }

    @Test
    fun `GIVEN an RTL being re-sent WHEN sending another RTL THEN the first one's late ACK answers it`() =
        testScope.runTest {
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_ACCEPTED), after = DURING_SECOND_ATTEMPT + ANSWER_DELAY)
            val first = async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }
            delay(DURING_SECOND_ATTEMPT)

            val result = listOf(first, async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) })
                .map { it.await() }

            result shouldBeEqualTo listOf(CommandResult.Superseded, CommandResult.Accepted)
        }

    @Test
    fun `GIVEN an RTL started and silent WHEN its ACK arrives in the late window THEN it is only logged`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_IN_PROGRESS).takeIf { command.confirmation == 0 } }
            answerLater(ack(MAV_RESULT_ACCEPTED), after = ANSWER_DELAY + IN_PROGRESS_TIMEOUT + HALF_AN_ATTEMPT)

            val result = repository.returnToLaunch(KEY)
            delay(LONG_AFTER)

            result shouldBeEqualTo noAnswer(attempts = 1, startedByVehicle = true)
            verifyOnce {
                Log.w(EXCHANGE_TAG, "RETURN_TO_LAUNCH to system 1: late answer 0 dropped")
            }
        }

    @Tag("REQ-043")
    @Tag("REQ-037")
    @Test
    fun `GIVEN a replay starts while the vehicle works on an RTL WHEN waiting THEN the wait ends at once`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_IN_PROGRESS).takeIf { command.confirmation == 0 } }
            backgroundScope.launch {
                delay(PAST_TWO_ATTEMPTS)
                sessions.value = REPLAY_SESSION
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo
                noAnswer(attempts = 1, startedByVehicle = true, retriesStopped = NotSentReason.Replay)
            currentTime shouldBeEqualTo PAST_TWO_ATTEMPTS
        }

    @Tag("REQ-043")
    @ParameterizedTest
    @MethodSource("closedRouteReasons")
    fun `GIVEN a closed route WHEN sending an RTL THEN nothing is sent, for the route's reason`(reason: NotSentReason) =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            route = CommandRoute.Closed(reason)

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo CommandResult.NotSent(reason)
            sent shouldBeEqualTo emptyList()
        }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a key no longer current WHEN sending each command THEN none is sent, as the key changed`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            currentKey = CHANGED_KEY

            val result =
                listOf(
                    repository.arm(KEY, NO_ACKNOWLEDGEMENTS),
                    repository.returnToLaunch(KEY),
                    repository.land(KEY),
                    repository.takeOff(KEY, ALTITUDE),
                )

            result shouldBeEqualTo List(4) { CommandResult.NotSent(NotSentReason.KeyChanged) }
            sent shouldBeEqualTo emptyList()
        }

    @Tag("REQ-050")
    @Test
    fun `GIVEN no current key WHEN sending an RTL THEN nothing is sent, as the key changed`() = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
        currentKey = null

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.KeyChanged)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-050")
    @ParameterizedTest
    @MethodSource("closedRouteReasons")
    fun `GIVEN a closed route and a changed key WHEN sending an RTL THEN nothing is sent, for the route's reason`(
        reason: NotSentReason,
    ) = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
        route = CommandRoute.Closed(reason)
        currentKey = CHANGED_KEY

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.NotSent(reason)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-050")
    @Tag("REQ-048")
    @Test
    fun `GIVEN a changed key and a red pre-flight item WHEN arming THEN it ends as key changed, never vetoed`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED, MAV_CMD_COMPONENT_ARM_DISARM) }
            armRefusal = { GPS_LOST }
            currentKey = CHANGED_KEY

            val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

            listOf(result, vetoAsked) shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.KeyChanged), 0)
        }

    @Tag("REQ-050")
    @Tag("REQ-044")
    @Test
    fun `GIVEN a changed key on a disarmed vehicle with a red item WHEN taking off THEN it ends as key changed`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) }
            vehicles.value = mapOf(SYSTEM to vehicle(LOITER, armed = false))
            takeOffRefusal = { GPS_LOST }
            currentKey = CHANGED_KEY

            val result = repository.takeOff(KEY, ALTITUDE)

            listOf(result, vetoAsked) shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.KeyChanged), 0)
        }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the key changes during the second attempt WHEN sending an RTL THEN no answer after two attempts`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_SECOND_ATTEMPT)
                currentKey = CHANGED_KEY
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 2, retriesStopped = NotSentReason.KeyChanged)
            sent.size shouldBeEqualTo 2
        }

    @Tag("REQ-050")
    @Tag("REQ-045")
    @Test
    fun `GIVEN the key changes during the second attempt WHEN sending an RTL THEN the uplink is not doubted`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_SECOND_ATTEMPT)
                currentKey = CHANGED_KEY
            }

            repository.returnToLaunch(KEY)

            uplink.health.value shouldBeEqualTo UplinkHealth.HEALTHY
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN the route changes during the second attempt WHEN sending an RTL THEN no answer, as the route changed`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_SECOND_ATTEMPT)
                route = CommandRoute.Closed(NotSentReason.RouteChanged)
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 2, retriesStopped = NotSentReason.RouteChanged)
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN a route accepted during the second attempt WHEN its answer comes THEN no answer, as the key changed`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_SECOND_ATTEMPT)
                route = CommandRoute.Open(OTHER_ADDRESS)
                currentKey = CHANGED_KEY
                messages.emit(ack(MAV_RESULT_ACCEPTED).copy(sender = OTHER_ADDRESS))
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 2, retriesStopped = NotSentReason.KeyChanged)
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN a new route accepted WHEN an RTL is answered from the first address THEN no answer`() =
        testScope.runTest {
            route = CommandRoute.Open(OTHER_ADDRESS)
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 3, retriesStopped = null)
        }

    @Tag("REQ-051")
    @Tag("REQ-045")
    @Test
    fun `GIVEN a new route accepted after an RTL without answer WHEN its late answer comes THEN awaits an answer`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_LATE_WINDOW)
                uplink.restartOn(OTHER_ADDRESS)
                messages.emit(ack(MAV_RESULT_ACCEPTED))
            }
            repository.returnToLaunch(KEY)
            delay(AFTER_LATE_WINDOW)

            val result = uplink.health.value.awaitsAnswer

            result shouldBeEqualTo true
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN an RTL in progress and a new route accepted WHEN its final answer comes THEN no answer`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_IN_PROGRESS).takeIf { command.confirmation == 0 } }
            backgroundScope.launch {
                delay(HALF_AN_ATTEMPT)
                currentKey = CHANGED_KEY
                messages.emit(ack(MAV_RESULT_ACCEPTED))
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo CommandResult.NoAnswer(attempts = 1, startedByVehicle = true, retriesStopped = null)
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN an RTL in progress and its route doubted WHEN its final answer comes THEN no answer`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_IN_PROGRESS).takeIf { command.confirmation == 0 } }
            backgroundScope.launch {
                delay(HALF_AN_ATTEMPT)
                route = CommandRoute.Closed(NotSentReason.RouteChanged)
                messages.emit(ack(MAV_RESULT_ACCEPTED))
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo CommandResult.NoAnswer(attempts = 1, startedByVehicle = true, retriesStopped = null)
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN the route opens elsewhere on the same key WHEN an RTL retries THEN no retry leaves`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(HALF_AN_ATTEMPT)
                route = CommandRoute.Open(OTHER_ADDRESS)
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 1, retriesStopped = NotSentReason.RouteChanged)
            sent.size shouldBeEqualTo 1
        }

    @Tag("REQ-051")
    @Tag("REQ-045")
    @Test
    fun `GIVEN a route accepted during an RTL's last attempt WHEN it ends unanswered THEN no doubt is marked`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(PAST_TWO_ATTEMPTS)
                uplink.restartOn(OTHER_ADDRESS)
            }
            repository.returnToLaunch(KEY)

            val result = uplink.health.value.unansweredSince

            result shouldBeEqualTo null
        }

    @Tag("REQ-050")
    @Tag("REQ-044")
    @Test
    fun `GIVEN the key changes and no HEARTBEAT shows GUIDED WHEN taking off THEN it ends as key changed`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            backgroundScope.launch {
                delay(DURING_GUIDED_WAIT)
                currentKey = CHANGED_KEY
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.KeyChanged)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-050")
    @Tag("REQ-044")
    @Test
    fun `GIVEN the key changes while waiting for GUIDED WHEN taking off THEN no take off is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) }
            backgroundScope.launch {
                delay(DURING_GUIDED_WAIT)
                currentKey = CHANGED_KEY
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.KeyChanged)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link is lost during the second attempt WHEN sending an RTL THEN no answer after two attempts`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(DURING_SECOND_ATTEMPT)
                route = CommandRoute.Closed(NotSentReason.LinkLost)
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 2, retriesStopped = NotSentReason.LinkLost)
            sent.size shouldBeEqualTo 2
        }

    @Tag("REQ-043")
    @Tag("REQ-037")
    @Test
    fun `GIVEN a replay starts during the first attempt WHEN sending an RTL THEN the wait ends at once`() =
        testScope.runTest {
            vehicleAnswers { null }
            backgroundScope.launch {
                delay(HALF_AN_ATTEMPT)
                sessions.value = REPLAY_SESSION
            }

            val result = repository.returnToLaunch(KEY)

            result shouldBeEqualTo noAnswer(attempts = 1, retriesStopped = NotSentReason.Replay)
            currentTime shouldBeEqualTo HALF_AN_ATTEMPT
        }

    @Test
    fun `GIVEN the socket fails to send WHEN sending an RTL THEN it is not sent`() = testScope.runTest {
        coEvery { sender.send(any<CommandLong>(), any<() -> CommandRoute>()) } returns
            CommandSendResult.NotSent(NotSentReason.SendFailed)

        val result = repository.returnToLaunch(KEY)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.SendFailed)
    }

    @Test
    fun `GIVEN its caller is cancelled WHEN an RTL is being re-sent THEN the RTL goes on until answered`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED).takeIf { command.confirmation == 2 } }
            val caller = launch { repository.returnToLaunch(KEY) }
            delay(HALF_AN_ATTEMPT)

            caller.cancel()
            delay(LONG_AFTER)

            sent.map { it.confirmation } shouldBeEqualTo listOf(0, 1, 2)
            verifyOnce {
                Log.i(REPOSITORY_TAG, "RETURN_TO_LAUNCH to system 1: Accepted")
            }
        }

    @Test
    fun `GIVEN an RTL without answer WHEN it ends THEN its result is logged once, without the vehicle's address`() =
        testScope.runTest {
            vehicleAnswers { null }

            repository.returnToLaunch(KEY)

            verifyOnce {
                Log.w(
                    REPOSITORY_TAG,
                    "RETURN_TO_LAUNCH to system 1: NoAnswer(attempts=3, startedByVehicle=false, retriesStopped=null)",
                )
            }
            verifyNever {
                Log.w(any(), match<String> { VEHICLE_ADDRESS.port.toString() in it })
                Log.i(any(), any<String>())
            }
        }

    @Test
    fun `GIVEN the vehicle never answers WHEN sending an RTL THEN pending shows each attempt and then nothing`() =
        testScope.runTest {
            val states = mutableListOf<PendingCommand?>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.pending.toList(states) }
            vehicleAnswers { null }

            repository.returnToLaunch(KEY)

            states shouldBeEqualTo listOf(
                null,
                pendingRtl(PendingState.Waiting(attempt = 1)),
                pendingRtl(PendingState.Waiting(attempt = 2)),
                pendingRtl(PendingState.Waiting(attempt = 3)),
                null,
            )
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN armed in Loiter WHEN taking off THEN GUIDED first and NAV_TAKEOFF once a HEARTBEAT shows it`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.Accepted
            sent shouldBeEqualTo listOf(
                commandLong(MAV_CMD_DO_SET_MODE, param1 = MAV_MODE_FLAG_CUSTOM_MODE_ENABLED, param2 = GUIDED_MODE),
                commandLong(MAV_CMD_NAV_TAKEOFF, param7 = ALTITUDE),
            )
            currentTime shouldBeEqualTo ANSWER_DELAY + HEARTBEAT_DELAY + ANSWER_DELAY
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN armed in GUIDED WHEN taking off THEN only NAV_TAKEOFF is sent`() = testScope.runTest {
        vehicleStreamsGround()
        vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.Accepted
        sent shouldBeEqualTo listOf(commandLong(MAV_CMD_NAV_TAKEOFF, param7 = ALTITUDE))
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the vehicle denies GUIDED WHEN taking off THEN the mode is not changed and no take off is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> ack(MAV_RESULT_DENIED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.ModeNotChanged(CommandResult.Rejected(Rejection.DENIED, reason = null))
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the mode change gets no answer WHEN taking off THEN it is sent once and no take off follows`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { null }

            val result = repository.takeOff(KEY, ALTITUDE)
            delay(LONG_AFTER)

            result shouldBeEqualTo CommandResult.ModeNotChanged(noAnswer(attempts = 1))
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN GUIDED accepted but no HEARTBEAT shows it WHEN taking off THEN it stops at 2,5 s`() = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.ModeNotChanged(modeChange = null)
        sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        currentTime shouldBeEqualTo ANSWER_DELAY + GUIDED_CONFIRM_TIMEOUT
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the vehicle refuses the take off WHEN taking off THEN it is rejected and never re-sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
            vehicleAnswers { command -> ack(MAV_RESULT_FAILED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)
            delay(LONG_AFTER)

            result shouldBeEqualTo CommandResult.Rejected(Rejection.FAILED, reason = null)
            sent.size shouldBeEqualTo 1
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the take off gets no answer WHEN taking off THEN it is sent once and never again`() = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command -> switchesToGuided(command) }

        val result = repository.takeOff(KEY, ALTITUDE)
        delay(LONG_AFTER)

        result shouldBeEqualTo noAnswer(attempts = 1)
        sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE, MAV_CMD_NAV_TAKEOFF)
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN already in GUIDED with the link lost WHEN taking off THEN it is not sent, never stopped`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
            route = CommandRoute.Closed(NotSentReason.LinkLost)

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.LinkLost)
        }

    @Tag("REQ-044")
    @Tag("REQ-043")
    @Test
    fun `GIVEN the link is lost while waiting for GUIDED WHEN taking off THEN no take off is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) }
            backgroundScope.launch {
                delay(DURING_GUIDED_WAIT)
                route = CommandRoute.Closed(NotSentReason.LinkLost)
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.LinkLost)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the vehicle disarms while switching to GUIDED WHEN taking off THEN no take off is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command ->
                heartbeatLater(after = ANSWER_DELAY + HEARTBEAT_DELAY) { vehicle(GUIDED, armed = false) }
                ack(MAV_RESULT_ACCEPTED, command.command)
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.NotArmed)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a disarmed vehicle WHEN taking off THEN nothing is sent`() = testScope.runTest {
        vehicleStreamsGround()
        vehicles.value = mapOf(SYSTEM to vehicle(LOITER, armed = false))
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotArmed)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-044")
    @ParameterizedTest
    @ValueSource(floats = [1.9f, 30.1f, Float.NaN])
    fun `GIVEN an altitude outside 2 to 30 m WHEN taking off THEN nothing is sent`(altitude: Float) =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.takeOff(KEY, altitude)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.AltitudeOutOfRange)
            sent shouldBeEqualTo emptyList()
        }

    @Tag("REQ-044")
    @ParameterizedTest
    @ValueSource(longs = [DURING_MODE_CHANGE, DURING_GUIDED_WAIT, DURING_TAKE_OFF])
    fun `GIVEN a take off at any step WHEN sending an RTL THEN the take off is superseded and the RTL sent at once`(
        rtlAt: Long,
    ) = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command ->
            when (command.command) {
                MAV_CMD_DO_SET_MODE -> switchesToGuided(command)
                MAV_CMD_NAV_TAKEOFF -> ack(MAV_RESULT_IN_PROGRESS, MAV_CMD_NAV_TAKEOFF)
                else -> ack(MAV_RESULT_ACCEPTED)
            }
        }
        val takeOff = async(start = CoroutineStart.UNDISPATCHED) { repository.takeOff(KEY, ALTITUDE) }
        delay(rtlAt)

        val rtl = async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }
        val result = listOf(takeOff.await(), rtl.await())
        delay(LONG_AFTER)

        result shouldBeEqualTo listOf(CommandResult.Superseded, CommandResult.Accepted)
        sent.last().command shouldBeEqualTo MAV_CMD_NAV_RETURN_TO_LAUNCH
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off pending WHEN arming THEN the arm is not sent and the take off goes on`() = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }
        val takeOff = async(start = CoroutineStart.UNDISPATCHED) { repository.takeOff(KEY, ALTITUDE) }

        val result = listOf(repository.arm(KEY, NO_ACKNOWLEDGEMENTS), takeOff.await())

        result shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.Busy), CommandResult.Accepted)
        sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE, MAV_CMD_NAV_TAKEOFF)
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off without answer 5 s ago WHEN taking off again THEN it is not sent`() = testScope.runTest {
        vehicleStreamsGround()
        vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
        vehicleAnswers { null }
        repository.takeOff(KEY, ALTITUDE)
        delay(WITHIN_ARM_LATE_WINDOW)

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
        sent.size shouldBeEqualTo 1
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a mode change just ended without answer WHEN taking off again THEN it is not sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { null }
            repository.takeOff(KEY, ALTITUDE)

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off without answer past its 10 s late window WHEN taking off again THEN it is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command).takeIf { sent.size == 2 } }
            repository.takeOff(KEY, ALTITUDE)
            delay(PAST_ARM_LATE_WINDOW)

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.Accepted
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN armed in Loiter WHEN taking off THEN pending shows the take off through both steps`() =
        testScope.runTest {
            vehicleStreamsGround()
            val states = mutableListOf<PendingCommand?>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.pending.toList(states) }
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

            repository.takeOff(KEY, ALTITUDE)

            states shouldBeEqualTo listOf(
                null,
                PendingCommand(SYSTEM, VehicleCommand.TAKE_OFF, PendingState.Waiting(attempt = 1)),
                null,
            )
        }

    @Tag("REQ-044")
    @Tag("REQ-052")
    @ParameterizedTest
    @ValueSource(
        ints = [
            MAV_LANDED_STATE_UNDEFINED,
            MAV_LANDED_STATE_IN_AIR,
            MAV_LANDED_STATE_TAKEOFF,
            MAV_LANDED_STATE_LANDING,
        ],
    )
    fun `GIVEN a landed state other than on the ground WHEN taking off THEN nothing is sent`(state: Int) =
        testScope.runTest {
            landedState = state
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotLanded)
            sent shouldBeEqualTo emptyList()
        }

    @Tag("REQ-044")
    @Tag("REQ-052")
    @Test
    fun `GIVEN no landed state received WHEN taking off THEN nothing is sent`() = testScope.runTest {
        vehicleStreamsPositionOnly()
        vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotLanded)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN on the ground but over 1 m above home WHEN taking off THEN nothing is sent`() = testScope.runTest {
        relativeAltMillimetres = OVER_A_METRE
        vehicleStreamsGround()
        vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotLanded)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN on the ground but climbing at 1 m per s WHEN taking off THEN nothing is sent`() = testScope.runTest {
        vzCentimetresPerSecond = CLIMBING_A_METRE_PER_SECOND
        vehicleStreamsGround()
        vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotLanded)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN the vehicle leaves the ground while switching to GUIDED WHEN taking off THEN no take off is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) }
            backgroundScope.launch {
                delay(DURING_GUIDED_WAIT)
                landedState = MAV_LANDED_STATE_IN_AIR
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.NotLanded)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Tag("REQ-043")
    @ParameterizedTest
    @MethodSource("sessionEndReasons")
    fun `GIVEN a fresh ON_GROUND but a closed route WHEN taking off THEN nothing is sent, for the route's reason`(
        reason: NotSentReason,
    ) = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }
        route = CommandRoute.Closed(reason)

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.NotSent(reason)
        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-044")
    @Tag("REQ-043")
    @Test
    fun `GIVEN the link is lost and no HEARTBEAT shows GUIDED WHEN taking off THEN it ends as link lost`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            backgroundScope.launch {
                delay(DURING_GUIDED_WAIT)
                route = CommandRoute.Closed(NotSentReason.LinkLost)
            }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(NotSentReason.LinkLost)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off superseded by a land WHEN taking off again 5 s later THEN it is not sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command ->
                when (command.command) {
                    MAV_CMD_DO_SET_MODE -> switchesToGuided(command)
                    MAV_CMD_NAV_TAKEOFF -> null
                    else -> ack(MAV_RESULT_ACCEPTED, command.command)
                }
            }
            backgroundScope.launch { repository.takeOff(KEY, ALTITUDE) }
            delay(DURING_TAKE_OFF)
            repository.land(KEY)
            delay(WITHIN_ARM_LATE_WINDOW)

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE, MAV_CMD_NAV_TAKEOFF, MAV_CMD_NAV_LAND)
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off superseded by a land WHEN taking off again past 10 s THEN it is sent`() = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command ->
            when (command.command) {
                MAV_CMD_DO_SET_MODE -> switchesToGuided(command)
                MAV_CMD_NAV_TAKEOFF -> ack(MAV_RESULT_ACCEPTED, command.command).takeIf { sent.size > 3 }
                else -> ack(MAV_RESULT_ACCEPTED, command.command)
            }
        }
        backgroundScope.launch { repository.takeOff(KEY, ALTITUDE) }
        delay(DURING_TAKE_OFF)
        repository.land(KEY)
        delay(PAST_ARM_LATE_WINDOW)

        val result = repository.takeOff(KEY, ALTITUDE)

        result shouldBeEqualTo CommandResult.Accepted
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN an RTL pending WHEN taking off THEN the take off is not sent and the RTL goes on`() = testScope.runTest {
        vehicleStreamsGround()
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED).takeIf { command.confirmation == 2 } }
        val rtl = async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }
        delay(DURING_SECOND_ATTEMPT)

        val result = listOf(repository.takeOff(KEY, ALTITUDE), rtl.await())

        result shouldBeEqualTo listOf(CommandResult.NotSent(NotSentReason.Busy), CommandResult.Accepted)
        sent.map { it.command }.distinct() shouldBeEqualTo listOf(MAV_CMD_NAV_RETURN_TO_LAUNCH)
    }

    @Tag("REQ-044")
    @Test
    fun `GIVEN a take off answered after its timeout WHEN taking off THEN no answer and the late ACK is only logged`() =
        testScope.runTest {
            vehicles.value = mapOf(SYSTEM to vehicle(GUIDED, armed = true))
            vehicleStreamsGround()
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_ACCEPTED, MAV_CMD_NAV_TAKEOFF), after = PAST_ONE_ATTEMPT)

            val result = repository.takeOff(KEY, ALTITUDE)
            delay(LONG_AFTER)

            result shouldBeEqualTo noAnswer(attempts = 1)
            verifyOnce {
                Log.w(EXCHANGE_TAG, "TAKE_OFF to system 1: late answer 0 dropped")
            }
        }

    @Tag("REQ-044")
    @Test
    fun `GIVEN its caller is cancelled while waiting for GUIDED WHEN taking off THEN the take off still goes on`() =
        testScope.runTest {
            vehicleStreamsGround()
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }
            val caller = launch { repository.takeOff(KEY, ALTITUDE) }
            delay(DURING_GUIDED_WAIT)

            caller.cancel()
            delay(LONG_AFTER)

            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_DO_SET_MODE, MAV_CMD_NAV_TAKEOFF)
            verifyOnce {
                Log.i(REPOSITORY_TAG, "TAKE_OFF to system 1: Accepted")
            }
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN a red pre-flight item WHEN arming THEN nothing is sent, with the red items`() = testScope.runTest {
        armRefusal = { GPS_LOST }
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.NotSent(GPS_LOST)
        sent.shouldBeEmpty()
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an amber item not acknowledged WHEN arming THEN nothing is sent, with that item`() = testScope.runTest {
        armRefusal = { acknowledged -> UNACKNOWLEDGED.takeUnless { acknowledged == ACKNOWLEDGED } }
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

        val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.NotSent(UNACKNOWLEDGED)
        sent.shouldBeEmpty()
    }

    @Tag("REQ-048")
    @Test
    fun `GIVEN the amber items acknowledged WHEN arming THEN it is sent, judged on those acknowledgements`() =
        testScope.runTest {
            armRefusal = { acknowledged -> UNACKNOWLEDGED.takeUnless { acknowledged == ACKNOWLEDGED } }
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.arm(KEY, ACKNOWLEDGED)

            result shouldBeEqualTo CommandResult.Accepted
            sent shouldBeEqualTo listOf(commandLong(MAV_CMD_COMPONENT_ARM_DISARM, param1 = 1f))
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an item that turns red after the arm was admitted WHEN the sender checks THEN nothing is sent`() =
        testScope.runTest {
            var checks = 0
            armRefusal = { if (++checks > 1) GPS_LOST else null }
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(GPS_LOST)
            sent.shouldBeEmpty()
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN a red pre-flight item WHEN taking off THEN neither the mode change nor NAV_TAKEOFF is sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            takeOffRefusal = { GPS_LOST }
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.NotSent(GPS_LOST)
            sent.shouldBeEmpty()
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN an item that turns red after the mode change WHEN taking off THEN NAV_TAKEOFF is not sent`() =
        testScope.runTest {
            vehicleStreamsGround()
            takeOffRefusal = { GPS_LOST.takeIf { sent.isNotEmpty() } }
            vehicleAnswers { command -> switchesToGuided(command) ?: ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = repository.takeOff(KEY, ALTITUDE)

            result shouldBeEqualTo CommandResult.TakeOffStopped(GPS_LOST)
            sent shouldBeEqualTo listOf(
                commandLong(MAV_CMD_DO_SET_MODE, param1 = MAV_MODE_FLAG_CUSTOM_MODE_ENABLED, param2 = GUIDED_MODE),
            )
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN in flight with the GPS fix lost WHEN sending RTL and then land THEN both are sent, never vetoed`() =
        testScope.runTest {
            vehicles.value = mapOf(SYSTEM to vehicle(LOITER, armed = true))
            armRefusal = { GPS_LOST }
            takeOffRefusal = { GPS_LOST }
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = listOf(repository.returnToLaunch(KEY), repository.land(KEY))

            result shouldBeEqualTo List(2) { CommandResult.Accepted }
            sent shouldBeEqualTo listOf(commandLong(MAV_CMD_NAV_RETURN_TO_LAUNCH), commandLong(MAV_CMD_NAV_LAND))
            vetoAsked shouldBeEqualTo 0
        }

    @Tag("REQ-048")
    @Test
    fun `GIVEN in flight with a critical battery WHEN sending RTL and then land THEN both are sent, never vetoed`() =
        testScope.runTest {
            vehicles.value = mapOf(SYSTEM to vehicle(LOITER, armed = true))
            armRefusal = { BATTERY_CRITICAL }
            takeOffRefusal = { BATTERY_CRITICAL }
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }

            val result = listOf(repository.returnToLaunch(KEY), repository.land(KEY))

            result shouldBeEqualTo List(2) { CommandResult.Accepted }
            sent shouldBeEqualTo listOf(commandLong(MAV_CMD_NAV_RETURN_TO_LAUNCH), commandLong(MAV_CMD_NAV_LAND))
            vetoAsked shouldBeEqualTo 0
        }

    /**
     * The vehicle answers each COMMAND_LONG the sender lets out with [answer], [ANSWER_DELAY] later, or not at all when
     * it gives `null`. The sender reads the route as the real one does, under its lock, before each frame.
     */
    private fun TestScope.vehicleAnswers(answer: (CommandLong) -> ReceivedMessage?) {
        coEvery { sender.send(any<CommandLong>(), any<() -> CommandRoute>()) } coAnswers {
            when (val current = secondArg<() -> CommandRoute>()()) {
                is CommandRoute.Closed -> CommandSendResult.NotSent(current.reason)

                is CommandRoute.Open -> {
                    val command = firstArg<CommandLong>()
                    sent += command
                    answer(command)?.let { answerLater(it, after = ANSWER_DELAY) }
                    CommandSendResult.Sent
                }
            }
        }
    }

    /** Puts [answer] on the link [after] virtual ms from now. */
    private fun TestScope.answerLater(answer: ReceivedMessage, after: Long) {
        backgroundScope.launch {
            delay(after)
            messages.emit(answer)
        }
    }

    /**
     * Accepts a change to GUIDED, whose HEARTBEAT shows it [HEARTBEAT_DELAY] after the ACK; `null` for any other
     * command.
     */
    private fun TestScope.switchesToGuided(command: CommandLong): ReceivedMessage? {
        if (command.command != MAV_CMD_DO_SET_MODE) return null
        heartbeatLater(after = ANSWER_DELAY + HEARTBEAT_DELAY) { vehicle(GUIDED, armed = true) }
        return ack(MAV_RESULT_ACCEPTED, MAV_CMD_DO_SET_MODE)
    }

    /** Replaces the vehicle as its next HEARTBEAT would, [after] virtual ms from now. */
    private fun TestScope.heartbeatLater(after: Long, vehicle: () -> Vehicle) {
        backgroundScope.launch {
            delay(after)
            vehicles.value = mapOf(SYSTEM to vehicle())
        }
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload running WHEN arming or taking off THEN neither is sent and the upload is the reason`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            repository.admitUpload()

            val result = listOf(repository.arm(KEY, NO_ACKNOWLEDGEMENTS), repository.takeOff(KEY, altitudeMetres = 10f))

            result shouldBeEqualTo List(2) { CommandResult.NotSent(NotSentReason.UploadRunning) }
            sent.shouldBeEmpty()
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload running WHEN sending an RTL and a land THEN both go, never waiting for it`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            repository.admitUpload()

            val result = listOf(repository.returnToLaunch(KEY), repository.land(KEY))

            result shouldBeEqualTo List(2) { CommandResult.Accepted }
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an RTL waiting for its answer WHEN an upload asks to start THEN it is not admitted`() =
        testScope.runTest {
            vehicleAnswers { null }
            async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }

            val result = repository.admitUpload()

            result shouldBeEqualTo null
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an RTL left without answer moments ago WHEN an upload asks to start THEN it is not admitted`() =
        testScope.runTest {
            vehicleAnswers { null }
            repository.returnToLaunch(KEY)

            val result = repository.admitUpload()

            result shouldBeEqualTo null
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload running WHEN another asks to start THEN it is not admitted`() = testScope.runTest {
        repository.admitUpload()

        val result = repository.admitUpload()

        result shouldBeEqualTo null
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload ended with its clear answered WHEN the next asks to start THEN it is admitted at once`() =
        testScope.runTest {
            repository.uploadEnded(checkNotNull(repository.admitUpload()), clearUnanswered = false)

            val result = repository.admitUpload()

            result.shouldNotBeNull()
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload whose clear had no answer WHEN the next asks within 1,5 s and after THEN only after`() =
        testScope.runTest {
            repository.uploadEnded(checkNotNull(repository.admitUpload()), clearUnanswered = true)
            delay(CommandExchange.LATE_WINDOW - ONE_MILLISECOND)
            val within = repository.admitUpload()
            delay(ONE_MILLISECOND)

            val result = within to repository.admitUpload()

            result.first shouldBeEqualTo null
            result.second.shouldNotBeNull()
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN a free link WHEN asked twice whether it admits an upload THEN it does, and asking takes nothing`() =
        testScope.runTest {
            val first = repository.refusalToUpload()

            val result = first to repository.refusalToUpload()

            result shouldBeEqualTo (null to null)
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an upload running, then ended WHEN asked whether it admits another THEN only once it ended`() =
        testScope.runTest {
            val token = checkNotNull(repository.admitUpload())
            val running = repository.refusalToUpload()
            repository.uploadEnded(token, clearUnanswered = false)

            val result = running to repository.refusalToUpload()

            result shouldBeEqualTo (NotSentReason.Busy to null)
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a free link WHEN a key action asks THEN it is admitted and no upload starts until it ends`() =
        testScope.runTest {
            val token = repository.admitKeyAction()

            val result = Triple(token, repository.admitUpload(), repository.refusalToUpload())

            result.first.shouldNotBeNull()
            result.second shouldBeEqualTo null
            result.third shouldBeEqualTo NotSentReason.KeyChanging
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action ended WHEN an upload asks to start THEN it is admitted`() = testScope.runTest {
        repository.keyActionEnded(checkNotNull(repository.admitKeyAction()))

        val result = repository.admitUpload()

        result.shouldNotBeNull()
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action running WHEN another asks THEN it is not admitted`() = testScope.runTest {
        repository.admitKeyAction()

        val result = repository.admitKeyAction()

        result shouldBeEqualTo null
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an upload running WHEN a key action asks THEN it is not admitted, and the upload is running`() =
        testScope.runTest {
            repository.admitUpload()

            val result = repository.admitKeyAction() to repository.uploading.value

            result shouldBeEqualTo (null to true)
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an RTL waiting for its answer WHEN a key action asks THEN it is admitted`() = testScope.runTest {
        vehicleAnswers { null }
        async(start = CoroutineStart.UNDISPATCHED) { repository.returnToLaunch(KEY) }

        val result = repository.admitKeyAction()

        result.shouldNotBeNull()
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an upload whose clear had no answer WHEN a key action asks within 8 s and after THEN only after`() =
        testScope.runTest {
            repository.uploadEnded(checkNotNull(repository.admitUpload()), clearUnanswered = true)
            delay(VEHICLE_RECEIVING - ONE_MILLISECOND)
            val within = repository.admitKeyAction() to repository.uploading.value
            delay(ONE_MILLISECOND)

            val result = within to (repository.admitKeyAction() to repository.uploading.value)

            result.first shouldBeEqualTo (null to true)
            result.second.first.shouldNotBeNull()
            result.second.second shouldBeEqualTo false
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an upload ended with its clear answered WHEN a key action asks THEN it is admitted at once`() =
        testScope.runTest {
            repository.uploadEnded(checkNotNull(repository.admitUpload()), clearUnanswered = false)

            val result = repository.admitKeyAction() to repository.uploading.value

            result.first.shouldNotBeNull()
            result.second shouldBeEqualTo false
        }

    @Tag("REQ-067")
    @ParameterizedTest
    @ValueSource(strings = ["arm", "take off"])
    fun `GIVEN an arm or take off waiting WHEN a key action asks THEN it is not admitted, and a command holds it`(
        command: String,
    ) = testScope.runTest {
        vehicleAnswers { null }
        async(start = CoroutineStart.UNDISPATCHED) { dangerous(command) }

        val result = repository.admitKeyAction() to repository.commanding.value

        result shouldBeEqualTo (null to true)
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an arm without answer WHEN a key action asks within its late window and after THEN only after`() =
        testScope.runTest {
            vehicleAnswers { null }
            repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            delay(DANGEROUS_LATE_WINDOW - ONE_MILLISECOND)
            val within = repository.admitKeyAction() to repository.commanding.value
            delay(ONE_MILLISECOND)
            runCurrent()

            val result = within to (repository.admitKeyAction() to repository.commanding.value)

            result.first shouldBeEqualTo (null to true)
            result.second.first.shouldNotBeNull()
            result.second.second shouldBeEqualTo false
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an arm accepted WHEN a key action asks within 10 s and after THEN only after, armed or not`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            delay(DANGEROUS_LATE_WINDOW - ONE_MILLISECOND)
            val within = repository.admitKeyAction() to repository.commanding.value
            delay(ONE_MILLISECOND)
            runCurrent()

            val result = within to (repository.admitKeyAction() to repository.commanding.value)

            result.first shouldBeEqualTo (null to true)
            result.second.first.shouldNotBeNull()
            result.second.second shouldBeEqualTo false
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an arm without answer then a new session WHEN a key action asks within 10 s THEN not admitted`() =
        testScope.runTest {
            vehicleAnswers { null }
            repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            sessions.value = REPLAY_SESSION
            delay(DANGEROUS_LATE_WINDOW - ONE_MILLISECOND)

            val result = repository.admitKeyAction() to repository.commanding.value

            result shouldBeEqualTo (null to true)
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an arm accepted late WHEN a key action asks within 10 s of that answer and after THEN only after`() =
        testScope.runTest {
            vehicleAnswers { null }
            answerLater(ack(MAV_RESULT_ACCEPTED, MAV_CMD_COMPONENT_ARM_DISARM), after = LATE_ANSWER)
            repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
            delay(LATE_ANSWER.milliseconds + DANGEROUS_LATE_WINDOW - ONE_MILLISECOND - currentTime.milliseconds)
            val within = repository.admitKeyAction()
            delay(ONE_MILLISECOND)
            runCurrent()

            val result = within to repository.admitKeyAction()

            result.first shouldBeEqualTo null
            result.second.shouldNotBeNull()
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an arm refused before it left WHEN a key action asks THEN it is admitted at once`() = testScope.runTest {
        armRefusal = { GPS_LOST }
        repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

        val result = repository.admitKeyAction() to repository.commanding.value

        result.first.shouldNotBeNull()
        result.second shouldBeEqualTo false
    }

    @Tag("REQ-067")
    @ParameterizedTest
    @ValueSource(strings = ["arm", "take off"])
    fun `GIVEN a key action running WHEN arming or taking off THEN nothing is sent, as the key is changing`(
        command: String,
    ) = testScope.runTest {
        vehicleAnswers { answered -> ack(MAV_RESULT_ACCEPTED, answered.command) }
        repository.admitKeyAction()

        val result = dangerous(command)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.KeyChanging)
        sent.shouldBeEmpty()
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action running WHEN sending an RTL and a land THEN both go, never waiting for it`() =
        testScope.runTest {
            vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
            repository.admitKeyAction()

            val result = listOf(repository.returnToLaunch(KEY), repository.land(KEY))

            result shouldBeEqualTo List(2) { CommandResult.Accepted }
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action ended WHEN arming THEN it is sent`() = testScope.runTest {
        vehicleAnswers { command -> ack(MAV_RESULT_ACCEPTED, command.command) }
        repository.keyActionEnded(checkNotNull(repository.admitKeyAction()))

        val result = repository.arm(KEY, NO_ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.Accepted
    }

    private suspend fun dangerous(command: String): CommandResult = when (command) {
        "arm" -> repository.arm(KEY, NO_ACKNOWLEDGEMENTS)
        else -> repository.takeOff(KEY, altitudeMetres = 10f)
    }

    private fun vehicle(mode: FlightMode, armed: Boolean) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, mode, armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = testScope.testScheduler.timeSource.markNow(),
        origin = DataOrigin.LIVE,
    )

    /**
     * The vehicle streams its landed state and its position every [TELEMETRY_PERIOD] ms, as [landedState],
     * [relativeAltMillimetres] and [vzCentimetresPerSecond] say at each moment.
     */
    private fun TestScope.vehicleStreamsGround() {
        backgroundScope.launch {
            while (true) {
                record(MavlinkMessage.ExtendedSysState(MAV_VTOL_STATE_MC, landedState))
                record(position())
                delay(TELEMETRY_PERIOD)
            }
        }
    }

    private fun TestScope.vehicleStreamsPositionOnly() {
        backgroundScope.launch {
            while (true) {
                record(position())
                delay(TELEMETRY_PERIOD)
            }
        }
    }

    private fun TestScope.position() = MavlinkMessage.GlobalPositionInt(
        timeBootMs = currentTime,
        lat = HOME_LAT,
        lon = HOME_LON,
        alt = HOME_ALT_MILLIMETRES + relativeAltMillimetres,
        relativeAlt = relativeAltMillimetres,
        vx = 0,
        vy = 0,
        vz = vzCentimetresPerSecond,
        hdg = UNKNOWN_HEADING,
    )

    private fun TestScope.record(message: MavlinkMessage) {
        telemetryStore.record(
            ReceivedMessage(
                VEHICLE_SYSTEM_ID,
                AUTOPILOT_COMPONENT_ID,
                message,
                VEHICLE_ADDRESS,
                session = FIRST_SESSION,
            ),
            testScheduler.timeSource.markNow(),
        )
    }

    private fun strangerAck(stranger: String): ReceivedMessage {
        val ack = ack(MAV_RESULT_ACCEPTED)
        return when (stranger) {
            "other command" -> ack(MAV_RESULT_ACCEPTED, MAV_CMD_NAV_LAND)
            "other system" -> ack.copy(systemId = 2)
            "other component" -> ack.copy(componentId = 2)
            "other address" -> ack.copy(sender = OTHER_ADDRESS)
            "other target" -> ack(MAV_RESULT_ACCEPTED, targetSystem = 254, targetComponent = 190)
            "old session" -> ack.copy(session = SessionId(FIRST_SESSION.origin, FIRST_SESSION.epoch - 1))
            else -> error("Unknown stranger $stranger")
        }
    }

    private companion object {
        val NO_ACKNOWLEDGEMENTS = PreflightAcknowledgements()
        val LIMITS_NOT_READ =
            PreflightItem(PreflightKind.BATTERY_LIMITS, PreflightColour.AMBER, PreflightReason.LimitsNotRead)
        val ACKNOWLEDGED =
            PreflightAcknowledgements(
                connection = 1,
                acknowledged = mapOf(LIMITS_NOT_READ to TestTimeSource().markNow()),
            )
        val UNACKNOWLEDGED = NotSentReason.PreflightUnacknowledged(listOf(LIMITS_NOT_READ))
        val GPS_LOST = NotSentReason.PreflightRed(
            listOf(PreflightItem(PreflightKind.GPS, PreflightColour.RED, PreflightReason.NoFix3d)),
        )
        val BATTERY_CRITICAL = NotSentReason.PreflightRed(
            listOf(PreflightItem(PreflightKind.BATTERY, PreflightColour.RED, PreflightReason.BatteryCritical)),
        )

        @JvmStatic
        fun closedRouteReasons(): List<NotSentReason> = listOf(
            NotSentReason.Replay,
            NotSentReason.NotActiveVehicle,
            NotSentReason.LinkLost,
            NotSentReason.RouteChanged,
        )

        @JvmStatic
        fun sessionEndReasons(): List<NotSentReason> = listOf(NotSentReason.Replay, NotSentReason.LinkLost)

        const val REPOSITORY_TAG = "CommandRepository"
        const val EXCHANGE_TAG = "CommandExchange"
        const val VEHICLE_SYSTEM_ID = 1
        const val AUTOPILOT_COMPONENT_ID = 1
        const val GCS_SYSTEM_ID = 255
        const val GCS_COMPONENT_ID = 190
        const val MAV_CMD_NAV_RETURN_TO_LAUNCH = 20
        const val MAV_CMD_NAV_LAND = 21
        const val MAV_CMD_NAV_TAKEOFF = 22
        const val MAV_CMD_DO_SET_MODE = 176
        const val MAV_CMD_COMPONENT_ARM_DISARM = 400
        const val MAV_RESULT_ACCEPTED = 0
        const val MAV_RESULT_DENIED = 2
        const val MAV_RESULT_FAILED = 4
        const val MAV_RESULT_IN_PROGRESS = 5
        const val UNKNOWN_PROGRESS = 255
        const val MAV_MODE_FLAG_CUSTOM_MODE_ENABLED = 1f
        const val GUIDED_MODE = 4f
        const val MAV_VTOL_STATE_MC = 3
        const val MAV_LANDED_STATE_UNDEFINED = 0
        const val MAV_LANDED_STATE_ON_GROUND = 1
        const val MAV_LANDED_STATE_IN_AIR = 2
        const val MAV_LANDED_STATE_TAKEOFF = 3
        const val MAV_LANDED_STATE_LANDING = 4
        const val HOME_LAT = -353_632_621
        const val HOME_LON = 1_491_652_374
        const val HOME_ALT_MILLIMETRES = 584_000
        const val UNKNOWN_HEADING = 65_535
        const val OVER_A_METRE = 1_010
        const val CLIMBING_A_METRE_PER_SECOND = -100
        const val ALTITUDE = 10f

        // Virtual milliseconds: an attempt waits 1.5 s, IN_PROGRESS 10 s more, the late window 1.5 s (arm's 10 s).
        const val ANSWER_DELAY = 50L
        const val HALF_AN_ATTEMPT = 750L
        const val PAST_ONE_ATTEMPT = 2_000L
        const val DURING_SECOND_ATTEMPT = 2_000L
        const val DURING_LATE_WINDOW = 4_700L
        const val AFTER_LATE_WINDOW = 2_000L
        const val PAST_TWO_ATTEMPTS = 3_500L
        const val THREE_ATTEMPTS = 4_500L
        const val IN_PROGRESS_TIMEOUT = 10_000L
        const val PAST_LATE_WINDOW = 2_000L
        const val WITHIN_ARM_LATE_WINDOW = 5_000L
        const val PAST_ARM_LATE_WINDOW = 10_500L
        const val LONG_AFTER = 20_000L
        val ONE_MILLISECOND = 1.milliseconds
        val VEHICLE_RECEIVING = 8.seconds
        val DANGEROUS_LATE_WINDOW = 10.seconds
        const val LATE_ANSWER = 10_500L
        const val HEARTBEAT_DELAY = 1_000L
        const val TELEMETRY_PERIOD = 100L
        const val GUIDED_CONFIRM_TIMEOUT = 2_500L
        const val DURING_MODE_CHANGE = 25L
        const val DURING_GUIDED_WAIT = 550L
        const val DURING_TAKE_OFF = 2_000L

        val SYSTEM = SystemId(VEHICLE_SYSTEM_ID)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val CHANGED_KEY = KEY.copy(connection = KEY.connection + 1)
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
        val OTHER_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_570)
        val OPEN_ROUTE = CommandRoute.Open(VEHICLE_ADDRESS)
        val LOITER = FlightMode.Named("Loiter")
        val GUIDED = FlightMode.Named("Guided")

        fun ack(
            result: Int,
            command: Int = MAV_CMD_NAV_RETURN_TO_LAUNCH,
            progress: Int = UNKNOWN_PROGRESS,
            targetSystem: Int = GCS_SYSTEM_ID,
            targetComponent: Int = GCS_COMPONENT_ID,
        ) = ReceivedMessage(
            systemId = VEHICLE_SYSTEM_ID,
            componentId = AUTOPILOT_COMPONENT_ID,
            message = CommandAck(command, result, progress, resultParam2 = 0, targetSystem, targetComponent),
            sender = VEHICLE_ADDRESS,
            session = FIRST_SESSION,
        )

        fun commandLong(command: Int, param1: Float = 0f, param2: Float = 0f, param7: Float = 0f) = CommandLong(
            targetSystem = VEHICLE_SYSTEM_ID,
            targetComponent = AUTOPILOT_COMPONENT_ID,
            command = command,
            confirmation = 0,
            param1 = param1,
            param2 = param2,
            param3 = 0f,
            param4 = 0f,
            param5 = 0f,
            param6 = 0f,
            param7 = param7,
        )

        fun acceptsOnlyLand(command: CommandLong) =
            ack(MAV_RESULT_ACCEPTED, MAV_CMD_NAV_LAND).takeIf { command.command == MAV_CMD_NAV_LAND }

        fun noAnswer(attempts: Int, startedByVehicle: Boolean = false, retriesStopped: NotSentReason? = null) =
            CommandResult.NoAnswer(attempts, startedByVehicle, retriesStopped)

        fun pendingRtl(state: PendingState) = PendingCommand(SYSTEM, VehicleCommand.RETURN_TO_LAUNCH, state)
    }
}
