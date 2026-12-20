package com.owindev.gcs.data.vehicle.command

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.preflight.PreflightAcknowledgements
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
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
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandLong
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource

/**
 * A route's start in virtual time, through the real exchange, with a mocked sender and a hand-fed link: the "vehicle"
 * answers a COMMAND_LONG 50 ms later from its autopilot (1/1) to this GCS (255/190), and a read asked for completes
 * [READ_TIME] ms later on the key. An accepted start's HEARTBEAT follows its ACK by [HEARTBEAT_DELAY] ms, as SITL's.
 * The gates are [RouteStartGatesTest]'s: here they close only on a missing read or on [gateRefusal]. `MAV_CMD_MISSION_START` and `MAV_RESULT` values come from `common.xml`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-060")
class DefaultCommandRepositoryStartTest {

    private val testScope = TestScope()
    private val sender: GcsMessageSender = mockk()
    private val session: LinkSession = mockk()
    private val messages = MutableSharedFlow<ReceivedMessage>()
    private val sessions = MutableStateFlow(FIRST_SESSION)
    private val sent = mutableListOf<CommandLong>()
    private val uplink = DefaultUplinkRepository(testScope.testScheduler.timeSource)
    private val keys = object : CommandKeys {
        override val commandKey = MutableStateFlow<CommandKey?>(KEY)

        override var currentKey: CommandKey? = KEY

        override fun routeTo(systemId: SystemId): CommandRoute = OPEN_ROUTE
    }
    private val read = MutableStateFlow<MissionRead>(MissionRead.Unknown(UnknownReason.NotRead))
    private var readTime: Long? = READ_TIME
    private var readKey = KEY
    private var readsAsked = 0
    private val reads = object : MissionReadRepository {
        override val read = this@DefaultCommandRepositoryStartTest.read

        override fun readAgain() {
            readsAsked++
            read.value = MissionRead.Unknown(UnknownReason.Reading)
            val took = readTime ?: return
            testScope.backgroundScope.launch {
                val startedAt = testScope.testScheduler.timeSource.markNow()
                delay(took)
                read.value = MissionRead.Read(readKey, ROUTE_ON_BOARD, startedAt)
            }
        }
    }
    private var gateRefusal: NotSentReason? = null
    private val gates: RouteStartGates = mockk()
    private val takeOff: TakeOffSequence = mockk()
    private val vehicleRepository: VehicleRepository = mockk()
    private val vehicles = MutableStateFlow(emptyMap<SystemId, Vehicle>())
    private var heartbeatAfterStart: (() -> Vehicle)? = { vehicle(armed = true) }

    private lateinit var repository: DefaultCommandRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { session.messages } returns messages
        every { session.session } returns sessions
        every { gates.routesFor(KEY, ROUTE, ACKNOWLEDGEMENTS) } returns StartRoutes()
        every { vehicleRepository.vehicles } returns vehicles
        uplink.answersFrom(VEHICLE_ADDRESS)
        val exchange = CommandExchange(sender, session, uplink) { OPEN_ROUTE }
        repository = DefaultCommandRepository(
            exchange = exchange,
            takeOff = takeOff,
            routeStart = RouteStart(
                exchange,
                reads,
                gates,
                keys,
                vehicleRepository,
                testScope.testScheduler.timeSource,
            ),
            altitudeRule = TakeOffAltitudeRule(),
            routes = keys,
            preflight = NoVeto(),
            scope = testScope.backgroundScope,
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN every gate open WHEN starting the route THEN one MISSION_START leaves after the read`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
            sent shouldBeEqualTo listOf(MISSION_START)
            readsAsked shouldBeEqualTo 1
            currentTime shouldBeEqualTo READ_TIME + ANSWER_DELAY + HEARTBEAT_DELAY
        }

    @Test
    fun `GIVEN the mission read 10 s ago at most WHEN starting the route THEN it leaves at once with no new read`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            read.value = MissionRead.Read(KEY, ROUTE_ON_BOARD, markNow() - 10_000.milliseconds)

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
            readsAsked shouldBeEqualTo 0
            currentTime shouldBeEqualTo ANSWER_DELAY + HEARTBEAT_DELAY
        }

    @Test
    fun `GIVEN a read over 10 s old or on another key WHEN starting the route THEN the mission is read again`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            val unusable = listOf(
                MissionRead.Read(KEY, ROUTE_ON_BOARD, markNow() - 10_001.milliseconds),
                MissionRead.Read(OTHER_KEY, ROUTE_ON_BOARD, markNow()),
                MissionRead.Unknown(UnknownReason.NotRead),
            )

            unusable.forEach {
                read.value = it
                repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
            }

            readsAsked shouldBeEqualTo 3
        }

    @Test
    fun `GIVEN the mission being read WHEN starting the route THEN it waits for that read, with no other`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            reads.readAgain()
            delay(DURING_READ)

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
            readsAsked shouldBeEqualTo 1
            currentTime shouldBeEqualTo READ_TIME + ANSWER_DELAY + HEARTBEAT_DELAY
        }

    @ParameterizedTest
    @CsvSource("0, 1", "4, 0")
    fun `GIVEN an arm WHEN the vehicle answers THEN only an accepted one reads the mission`(
        mavResult: Int,
        reads: Int,
    ) = testScope.runTest {
        vehicleAnswers { ack(mavResult, command = it.command) }

        repository.arm(KEY, ACKNOWLEDGEMENTS)

        readsAsked shouldBeEqualTo reads
    }

    @Test
    fun `GIVEN a start accepted after the vehicle disarmed WHEN its HEARTBEAT says so THEN accepted, not armed`() =
        testScope.runTest {
            heartbeatAfterStart = { vehicle(armed = false) }
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.AcceptedNotArmed
            currentTime shouldBeEqualTo READ_TIME + ANSWER_DELAY + HEARTBEAT_DELAY
        }

    @Test
    fun `GIVEN only an armed HEARTBEAT as old as the answer WHEN 2,5 s pass THEN accepted, not shown armed`() =
        testScope.runTest {
            heartbeatAfterStart = null
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            backgroundScope.launch {
                delay(READ_TIME + ANSWER_DELAY)
                vehicles.value = mapOf(SYSTEM to vehicle(armed = true))
            }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.AcceptedNotArmed
            currentTime shouldBeEqualTo READ_TIME + ANSWER_DELAY + ARMED_BOUND
        }

    @Test
    fun `GIVEN a replayed HEARTBEAT WHEN a start is accepted THEN not shown armed`() = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
        heartbeatAfterStart = { vehicle(armed = true).copy(origin = DataOrigin.REPLAY) }

        val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.AcceptedNotArmed
    }

    @Test
    fun `GIVEN an armed HEARTBEAT once the key changed WHEN a start is accepted THEN not shown armed`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            heartbeatAfterStart = {
                keys.currentKey = OTHER_KEY
                vehicle(armed = true)
            }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.AcceptedNotArmed
        }

    @ParameterizedTest
    @EnumSource(VehicleCommand::class, names = ["RETURN_TO_LAUNCH", "LAND"])
    fun `GIVEN an accepted start waiting for its HEARTBEAT WHEN RTL or land is asked THEN it leaves at once`(
        command: VehicleCommand,
    ) = testScope.runTest {
        heartbeatAfterStart = null
        vehicleAnswers { ack(MAV_RESULT_ACCEPTED, command = it.command) }
        val start = async(start = CoroutineStart.UNDISPATCHED) {
            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
        }
        delay(READ_TIME + ANSWER_DELAY + DURING_READ)
        if (command == VehicleCommand.LAND) repository.land(KEY) else repository.returnToLaunch(KEY)
        val answeredAt = currentTime

        val result = start.await()

        result shouldBeEqualTo CommandResult.Superseded
        sent.size shouldBeEqualTo 2
        answeredAt shouldBeEqualTo READ_TIME + ANSWER_DELAY + DURING_READ + ANSWER_DELAY
    }

    @ParameterizedTest
    @CsvSource("0", "4")
    fun `GIVEN a start without answer WHEN a late one comes THEN it is told and nothing more leaves`(mavResult: Int) =
        testScope.runTest {
            val late = mutableListOf<CommandResult>()
            vehicleAnswers { null }
            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS, onLateAnswer = late::add)
            answerLater(ack(MAV_RESULT_IN_PROGRESS), after = ANSWER_DELAY)
            answerLater(ack(mavResult), after = WITHIN_LATE_WINDOW)

            delay(LONG_AFTER)

            late shouldBeEqualTo listOf(
                if (mavResult == MAV_RESULT_ACCEPTED) {
                    CommandResult.AcceptedLate
                } else {
                    CommandResult.Rejected(Rejection.FAILED, reason = null)
                },
            )
            sent shouldBeEqualTo listOf(MISSION_START)
        }

    @ParameterizedTest
    @CsvSource("2, DENIED", "3, UNSUPPORTED", "4, FAILED")
    fun `GIVEN the vehicle refuses the start WHEN starting the route THEN rejected and never sent again`(
        mavResult: Int,
        rejection: Rejection,
    ) = testScope.runTest {
        vehicleAnswers { ack(mavResult) }

        val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.Rejected(rejection, reason = null)
        sent shouldBeEqualTo listOf(MISSION_START)
    }

    @Test
    fun `GIVEN the vehicle answers TEMPORARILY_REJECTED WHEN starting the route THEN busy and never sent again`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_TEMPORARILY_REJECTED) }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Busy
            sent shouldBeEqualTo listOf(MISSION_START)
        }

    @Test
    fun `GIVEN IN_PROGRESS then ACCEPTED WHEN starting the route THEN accepted and sent once`() = testScope.runTest {
        vehicleAnswers { ack(MAV_RESULT_IN_PROGRESS) }
        answerLater(ack(MAV_RESULT_ACCEPTED), after = READ_TIME + IN_PROGRESS_ANSWER)

        val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.Accepted
        sent shouldBeEqualTo listOf(MISSION_START)
    }

    @Test
    fun `GIVEN IN_PROGRESS then silence WHEN starting the route THEN no answer 10 s later, started, sent once`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_IN_PROGRESS) }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NoAnswer(attempts = 1, startedByVehicle = true, retriesStopped = null)
            sent shouldBeEqualTo listOf(MISSION_START)
            currentTime shouldBeEqualTo READ_TIME + ANSWER_DELAY + IN_PROGRESS_TIMEOUT
        }

    @Test
    fun `GIVEN no answer WHEN starting the route THEN no answer after one attempt, never sent again`() =
        testScope.runTest {
            vehicleAnswers { null }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NoAnswer(attempts = 1, startedByVehicle = false, retriesStopped = null)
            sent shouldBeEqualTo listOf(MISSION_START)
        }

    @Test
    fun `GIVEN a start without answer WHEN starting again within 10 s THEN busy and nothing more leaves`() =
        testScope.runTest {
            vehicleAnswers { null }
            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
            delay(WITHIN_LATE_WINDOW)

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
            sent shouldBeEqualTo listOf(MISSION_START)
        }

    @Test
    fun `GIVEN an RTL during the read WHEN starting the route THEN superseded and no MISSION_START leaves`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED, command = it.command) }
            val start = async(start = CoroutineStart.UNDISPATCHED) {
                repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
            }
            delay(DURING_READ)
            repository.returnToLaunch(KEY)
            delay(LONG_AFTER)

            val result = start.await()

            result shouldBeEqualTo CommandResult.Superseded
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_NAV_RETURN_TO_LAUNCH)
        }

    @Test
    fun `GIVEN a land during the read WHEN starting the route THEN superseded and no MISSION_START leaves`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED, command = it.command) }
            val start = async(start = CoroutineStart.UNDISPATCHED) {
                repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
            }
            delay(DURING_READ)
            repository.land(KEY)
            delay(LONG_AFTER)

            val result = start.await()

            result shouldBeEqualTo CommandResult.Superseded
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_NAV_LAND)
        }

    @Test
    fun `GIVEN a start sent and then an RTL WHEN starting again within 10 s THEN busy, its late window kept`() =
        testScope.runTest {
            vehicleAnswers { command ->
                ack(MAV_RESULT_ACCEPTED, command.command).takeIf { command.command == MAV_CMD_NAV_RETURN_TO_LAUNCH }
            }
            backgroundScope.launch { repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS) }
            delay(READ_TIME + ANSWER_DELAY)
            repository.returnToLaunch(KEY)

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.Busy)
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_MISSION_START, MAV_CMD_NAV_RETURN_TO_LAUNCH)
        }

    @Test
    fun `GIVEN a read that never completes WHEN starting the route THEN not sent after 10 s, the read missing`() =
        testScope.runTest {
            readTime = null

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.MissionReadMissing)
            sent.shouldBeEmpty()
            currentTime shouldBeEqualTo READ_BOUND
        }

    @Test
    fun `GIVEN a read that ends on another key WHEN starting the route THEN it waits for its own until 10 s`() =
        testScope.runTest {
            readKey = OTHER_KEY

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.MissionReadMissing)
            currentTime shouldBeEqualTo READ_BOUND
        }

    @Test
    fun `GIVEN a gate that closes during the read WHEN starting the route THEN not sent, with its reason`() =
        testScope.runTest {
            backgroundScope.launch {
                delay(DURING_READ)
                gateRefusal = NotSentReason.NotAtFirstItem(seq = 3)
            }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.NotAtFirstItem(seq = 3))
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN a route no longer valid at the start WHEN it is refused THEN the log has no distance from home`() =
        testScope.runTest {
            val outside = RouteViolation.OutsideGeofence(item = 1, distanceMetres = 612.34)
            gateRefusal = NotSentReason.RouteNotValidNow(
                RouteVerdict.Invalid(listOf(outside, RouteViolation.LegOutsideGeofence(from = null, to = 1))),
            )

            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            verifyOnce {
                Log.w(
                    "CommandRepository",
                    "START_ROUTE to system 1: NotSent(RouteNotValidNow(OutsideGeofence, LegOutsideGeofence))",
                )
            }
        }

    @Test
    fun `GIVEN a start reading the mission WHEN reading what is pending THEN the start, preparing`() =
        testScope.runTest {
            backgroundScope.launch { repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS) }
            delay(DURING_READ)

            val result = repository.pending.value

            result shouldBeEqualTo PendingCommand(SYSTEM, VehicleCommand.START_ROUTE, PendingState.Preparing)
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action running WHEN starting the route THEN nothing is read or sent, as the key is changing`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED) }
            repository.admitKeyAction()

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.KeyChanging)
            sent.shouldBeEmpty()
            readsAsked shouldBeEqualTo 0
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action running WHEN the start slide asks what refuses it THEN the key is changing`() =
        testScope.runTest {
            repository.admitKeyAction()

            val result = repository.startRefusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo NotSentReason.KeyChanging
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a start reading the mission WHEN a key action asks THEN it is not admitted`() = testScope.runTest {
        backgroundScope.launch { repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS) }
        delay(DURING_READ)

        val result = repository.admitKeyAction() to repository.commanding.value

        result shouldBeEqualTo (null to true)
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a start without answer WHEN a key action asks within 10 s and after THEN only after`() =
        testScope.runTest {
            vehicleAnswers { null }
            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)
            delay(HELD_LATE_WINDOW - 1)
            val within = repository.admitKeyAction() to repository.commanding.value
            delay(1)
            runCurrent()

            val result = within to (repository.admitKeyAction() to repository.commanding.value)

            result.first shouldBeEqualTo (null to true)
            result.second.first.shouldNotBeNull()
            result.second.second shouldBeEqualTo false
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a start sent and then an RTL WHEN a key action asks within 10 s and after THEN only after`() =
        testScope.runTest {
            vehicleAnswers { command ->
                ack(MAV_RESULT_ACCEPTED, command.command).takeIf { command.command == MAV_CMD_NAV_RETURN_TO_LAUNCH }
            }
            backgroundScope.launch { repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS) }
            delay(READ_TIME + ANSWER_DELAY)
            val superseded = currentTime
            repository.returnToLaunch(KEY)
            delay(superseded + HELD_LATE_WINDOW - 1 - currentTime)
            val within = repository.admitKeyAction() to repository.commanding.value
            delay(1)
            runCurrent()

            val result = within to (repository.admitKeyAction() to repository.commanding.value)

            result.first shouldBeEqualTo (null to true)
            result.second.first.shouldNotBeNull()
            result.second.second shouldBeEqualTo false
        }

    @Test
    fun `GIVEN an RTL during the read WHEN starting again at once THEN it is sent, no late window held`() =
        testScope.runTest {
            vehicleAnswers { ack(MAV_RESULT_ACCEPTED, command = it.command) }
            backgroundScope.launch { repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS) }
            delay(DURING_READ)
            repository.returnToLaunch(KEY)

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
            sent.map { it.command } shouldBeEqualTo listOf(MAV_CMD_NAV_RETURN_TO_LAUNCH, MAV_CMD_MISSION_START)
        }

    @Test
    fun `GIVEN the key changed before the start WHEN starting the route THEN not sent at once and nothing read`() =
        testScope.runTest {
            keys.currentKey = OTHER_KEY

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.KeyChanged)
            readsAsked shouldBeEqualTo 0
            currentTime shouldBeEqualTo 0L
        }

    @Test
    fun `GIVEN the key changes during the read WHEN starting the route THEN not sent once it changes`() =
        testScope.runTest {
            readTime = null
            backgroundScope.launch {
                delay(DURING_READ)
                keys.currentKey = OTHER_KEY
                keys.commandKey.value = OTHER_KEY
            }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.NotSent(NotSentReason.KeyChanged)
            currentTime shouldBeEqualTo DURING_READ
        }

    @Test
    fun `GIVEN a gate that closes once the start left WHEN the vehicle accepts it THEN accepted, never dropped`() =
        testScope.runTest {
            vehicleAnswers {
                gateRefusal = NotSentReason.NotLanded
                ack(MAV_RESULT_ACCEPTED)
            }

            val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            result shouldBeEqualTo CommandResult.Accepted
        }

    @Test
    fun `GIVEN an upload running WHEN starting the route THEN not sent and nothing read`() = testScope.runTest {
        repository.admitUpload()

        val result = repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

        result shouldBeEqualTo CommandResult.NotSent(NotSentReason.UploadRunning)
        readsAsked shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN an upload running WHEN asked what would refuse a start THEN the upload, and the gates after it`() {
        every { gates.refusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS) } returns NotSentReason.NotArmed
        val token = repository.admitUpload()

        val during = repository.startRefusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS)
        repository.uploadEnded(checkNotNull(token), clearUnanswered = false)
        val after = repository.startRefusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS)

        listOf(during, after) shouldBeEqualTo listOf(NotSentReason.UploadRunning, NotSentReason.NotArmed)
    }

    @Test
    fun `GIVEN a start unanswered WHEN asked what would refuse another THEN busy until its late window ends`() =
        testScope.runTest {
            every { gates.refusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS) } returns null
            vehicleAnswers { null }
            repository.startRoute(KEY, ROUTE, ACKNOWLEDGEMENTS)

            val within = repository.startRefusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS)
            delay(LONG_AFTER)
            val after = repository.startRefusalNow(KEY, ROUTE, ACKNOWLEDGEMENTS)

            listOf(within, after) shouldBeEqualTo listOf(NotSentReason.Busy, null)
            sent shouldBeEqualTo listOf(MISSION_START)
            readsAsked shouldBeEqualTo 1
        }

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

    private fun TestScope.answerLater(answer: ReceivedMessage, after: Long) {
        backgroundScope.launch {
            delay(after)
            messages.emit(answer)
            if (answer == ack(MAV_RESULT_ACCEPTED)) {
                delay(HEARTBEAT_DELAY)
                heartbeatAfterStart?.let { vehicles.value = mapOf(SYSTEM to it()) }
            }
        }
    }

    private fun markNow() = testScope.testScheduler.timeSource.markNow()

    private fun vehicle(armed: Boolean) = Vehicle(
        state = VehicleState(SYSTEM, VehicleType.COPTER, FlightMode.Named("Auto"), armed),
        link = VehicleLink.CONNECTED,
        lastHeartbeat = markNow(),
        origin = DataOrigin.LIVE,
    )

    /** Closed only on what the real gates would read of the read, or on [gateRefusal]. */
    private inner class StartRoutes : CommandRoutes {

        override fun routeTo(systemId: SystemId): CommandRoute {
            val current = read.value
            val refusal = gateRefusal
            return when {
                keys.currentKey != KEY -> CommandRoute.Closed(NotSentReason.KeyChanged)

                current !is MissionRead.Read || current.key != KEY ->
                    CommandRoute.Closed(NotSentReason.MissionReadMissing)

                refusal != null -> CommandRoute.Closed(refusal)

                else -> OPEN_ROUTE
            }
        }
    }

    private class NoVeto : PreflightVeto {
        override fun refusalToArm(systemId: SystemId, acknowledged: PreflightAcknowledgements): NotSentReason? = null

        override fun refusalToTakeOff(systemId: SystemId): NotSentReason? = null
    }

    private companion object {
        const val VEHICLE_SYSTEM_ID = 1
        const val AUTOPILOT_COMPONENT_ID = 1
        const val GCS_SYSTEM_ID = 255
        const val GCS_COMPONENT_ID = 190
        const val MAV_CMD_NAV_RETURN_TO_LAUNCH = 20
        const val MAV_CMD_NAV_LAND = 21
        const val MAV_CMD_MISSION_START = 300
        const val MAV_RESULT_ACCEPTED = 0
        const val MAV_RESULT_TEMPORARILY_REJECTED = 1
        const val MAV_RESULT_IN_PROGRESS = 5
        const val UNKNOWN_PROGRESS = 255

        // Virtual milliseconds: a 7-item read took 0.25 s in SITL (#153), an attempt waits 1.5 s, IN_PROGRESS 10 s.
        const val READ_TIME = 250L
        const val READ_BOUND = 10_000L
        const val DURING_READ = 100L
        const val ANSWER_DELAY = 50L
        const val HEARTBEAT_DELAY = 1L
        const val ARMED_BOUND = 2_500L
        const val IN_PROGRESS_ANSWER = 3_000L
        const val IN_PROGRESS_TIMEOUT = 10_000L
        const val WITHIN_LATE_WINDOW = 5_000L
        const val HELD_LATE_WINDOW = 10_000L
        const val LONG_AFTER = 20_000L

        val SYSTEM = SystemId(VEHICLE_SYSTEM_ID)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val OTHER_KEY = KEY.copy(connection = KEY.connection - 1)
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
        val OPEN_ROUTE = CommandRoute.Open(VEHICLE_ADDRESS)
        val ACKNOWLEDGEMENTS = PreflightAcknowledgements()
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), RouteItem.ReturnToLaunch))
        val ROUTE_ON_BOARD = VehicleMission.Items(ROUTE.items.map(VehicleItem::Known))

        val MISSION_START = CommandLong(
            targetSystem = VEHICLE_SYSTEM_ID,
            targetComponent = AUTOPILOT_COMPONENT_ID,
            command = MAV_CMD_MISSION_START,
            confirmation = 0,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            param5 = 0f,
            param6 = 0f,
            param7 = 0f,
        )

        fun ack(result: Int, command: Int = MAV_CMD_MISSION_START) = ReceivedMessage(
            systemId = VEHICLE_SYSTEM_ID,
            componentId = AUTOPILOT_COMPONENT_ID,
            message = CommandAck(command, result, UNKNOWN_PROGRESS, resultParam2 = 0, GCS_SYSTEM_ID, GCS_COMPONENT_ID),
            sender = VEHICLE_ADDRESS,
            session = FIRST_SESSION,
        )
    }
}
