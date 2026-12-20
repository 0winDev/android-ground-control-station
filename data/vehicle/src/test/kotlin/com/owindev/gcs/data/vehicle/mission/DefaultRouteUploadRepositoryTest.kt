package com.owindev.gcs.data.vehicle.mission

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.NotJudgedReason
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.leavesUnknownMission
import com.owindev.gcs.core.domain.route.upload.unresolved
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
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.command.UploadAdmission
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.REPLAY_SESSION
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Named
import org.junit.jupiter.api.Named.named
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/**
 * The upload in virtual time, with a mocked sender that reads the gates as the real one does under its lock, and a
 * vehicle on a hand-fed link: 50 ms after a count or an item it asks for the next item with MISSION_REQUEST (40), as
 * ArduCopter does, and accepts after the last, from its autopilot (1/1) to this GCS (255/190). It streams a disarmed
 * HEARTBEAT, an ON_GROUND and its home every 250 ms unless a test changes them. MAV_MISSION_RESULT values come from
 * `common.xml`.
 */
// One vehicle and link for every way an upload ends; splitting it would copy them.
@Suppress("LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-057")
internal class DefaultRouteUploadRepositoryTest {

    private val testScope = TestScope()
    private val clock = testScope.testScheduler.timeSource
    private val sender: GcsMessageSender = mockk()
    private val session: LinkSession = mockk()
    private val messages = MutableSharedFlow<ReceivedMessage>()
    private val sessions = MutableStateFlow(FIRST_SESSION)
    private val sent = mutableListOf<MavlinkMessage>()
    private val sentAt = mutableListOf<Long>()
    private var route: CommandRoute = CommandRoute.Open(VEHICLE_ADDRESS)
    private var currentKey: CommandKey? = KEY
    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val keys = object : CommandKeys {
        override val commandKey = this@DefaultRouteUploadRepositoryTest.commandKey

        override val currentKey: CommandKey?
            get() = this@DefaultRouteUploadRepositoryTest.currentKey

        override fun routeTo(systemId: SystemId): CommandRoute =
            if (systemId == SYSTEM) route else CommandRoute.Closed(NotSentReason.NotActiveVehicle)
    }
    private val vehicleRepository: VehicleRepository = mockk()
    private val vehicles = MutableStateFlow(emptyMap<SystemId, Vehicle>())
    private val telemetryStore: TelemetryStore = mockk()
    private val telemetry = MutableStateFlow(emptyMap<SystemId, Telemetry>())
    private var armed = false
    private var link = VehicleLink.CONNECTED
    private var landed = LandedState.ON_GROUND
    private var slowedByTransfer = false
    private var answerDelay = ANSWER_DELAY
    private var answer: (MavlinkMessage) -> MavlinkMessage? = ::vehicleUploads
    private var admitted = true
    private var refusedFor: NotSentReason = NotSentReason.Busy
    private var stranger: ReceivedMessage? = null
    private val ended = mutableListOf<Boolean>()
    private var admissions = 0
    private var stateAtRelease: UploadState? = null
    private val admission = object : UploadAdmission {
        override fun refusalToUpload(): NotSentReason? = refusedFor.takeUnless { admitted }

        override fun admitUpload(): Any? = if (admitted) TOKEN.also { admissions++ } else null

        override fun uploadEnded(token: Any, clearUnanswered: Boolean) {
            ended += clearUnanswered
            stateAtRelease = repository.state.value
        }
    }
    private var readWait = Duration.ZERO
    private val readNotices = mutableListOf<String>()
    private val reads = object : MissionReads {
        override fun uploadStarted(): Duration = readWait.also { readNotices += "started" }

        override fun uploadEnded() {
            readNotices += "ended"
        }

        override val downloading: StateFlow<Boolean> = MutableStateFlow(false)
    }

    private lateinit var repository: DefaultRouteUploadRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { session.messages } returns messages
        every { session.session } returns sessions
        every { vehicleRepository.vehicles } returns vehicles
        every { telemetryStore.telemetry } returns telemetry
        coEvery { sender.sendMission(any(), any()) } coAnswers {
            val message = firstArg<MavlinkMessage>()
            when (val open = secondArg<() -> CommandRoute>()()) {
                is CommandRoute.Closed -> CommandSendResult.NotSent(open.reason)

                is CommandRoute.Open -> {
                    sent += message
                    sentAt += testScope.currentTime
                    answer(message)?.let { testScope.vehicleSends(it) }
                    CommandSendResult.Sent
                }
            }
        }
        val validator = RouteValidator(clock)
        repository = DefaultRouteUploadRepository(
            keys = keys,
            vehicles = vehicleRepository,
            preparer = UploadPreparer(keys, telemetryStore, validator),
            gates = UploadGates(keys, vehicleRepository, telemetryStore, LandedRule(), validator),
            sender = sender,
            session = session,
            admission = admission,
            reads = reads,
            runner = MissionUploadRunner(clock),
            // A supervisor, as the application's scope: an upload that breaks fails only its caller.
            scope = testScope.backgroundScope + SupervisorJob(testScope.backgroundScope.coroutineContext[Job]),
        )
        testScope.vehicleStreams()
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN a valid route WHEN uploaded THEN one count, each item asked for once, and accepted`() =
        testScope.runTest {
            val route = ROUTE

            val result = repository.upload(KEY, route)

            result shouldBeEqualTo UploadResult.Accepted
            sent shouldBeEqualTo listOf<MavlinkMessage>(COUNT) + PLAN_ITEMS
            ended shouldBeEqualTo listOf(false)
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN an upload WHEN it ends THEN the read-back was told it started, then that it ended`() =
        testScope.runTest {
            val route = ROUTE

            val result = repository.upload(KEY, route)

            result shouldBeEqualTo UploadResult.Accepted
            readNotices shouldBeEqualTo listOf("started", "ended")
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a read's answer still due WHEN an upload is admitted THEN its count leaves only once it is not`() =
        testScope.runTest {
            readWait = READ_WAIT

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.Accepted
            sentAt.first() shouldBeEqualTo READ_WAIT.inWholeMilliseconds
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a read's answer due and an arm meanwhile WHEN the count is due THEN none leaves and armed is why`() =
        testScope.runTest {
            readWait = READ_WAIT
            val upload = async(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            delay(ARM_DURING_WAIT)
            armed = true
            publishVehicle()

            val result = upload.await()

            result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Armed))
            sent.shouldBeEmpty()
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a read's answer due WHEN only the session changes meanwhile THEN the upload stops for the link`() =
        testScope.runTest {
            readWait = READ_WAIT
            val upload = async(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            delay(ARM_DURING_WAIT)
            sessions.value = SessionId(DataOrigin.LIVE, epoch = 2)

            val result = upload.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = NotSentReason.LinkLost,
                vehicleMayHold = OnBoardMission.PreviousCut(count = 4),
                clear = MissionClear.NoAnswer(stoppedBy = null),
            )
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN no read's answer due WHEN an upload is admitted THEN its count leaves at once`() = testScope.runTest {
        readWait = Duration.ZERO

        val result = repository.upload(KEY, ROUTE)

        result shouldBeEqualTo UploadResult.Accepted
        sentAt.first() shouldBeEqualTo 0L
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN a route not valid now WHEN uploaded THEN nothing leaves and the verdict is given`() = testScope.runTest {
        val tooHigh = Route(listOf(RouteItem.TakeOff(altitudeMetres = 121.0), RouteItem.ReturnToLaunch))

        val result = repository.upload(KEY, tooHigh)

        result shouldBeEqualTo UploadResult.NotSent(
            UploadNotSentReason.NotValid(RouteVerdict.Invalid(listOf(RouteViolation.AltitudeOutOfRange(0)))),
        )
        sent.shouldBeEmpty()
        ended.shouldBeEmpty()
        readNotices.shouldBeEmpty()
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link lost WHEN uploaded THEN nothing leaves and the link is the reason`() = testScope.runTest {
        route = CommandRoute.Closed(NotSentReason.LinkLost)

        val result = repository.upload(KEY, ROUTE)

        result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.LinkLost))
        sent.shouldBeEmpty()
    }

    @Test
    fun `GIVEN a command waiting or another upload WHEN uploaded THEN nothing leaves and it is busy`() =
        testScope.runTest {
            admitted = false

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Busy))
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN the vehicle armed WHEN uploaded THEN no count leaves and armed is the reason`() = testScope.runTest {
        armed = true
        delay(STREAM_PERIOD)

        val result = repository.upload(KEY, ROUTE)

        result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Armed))
        sent.shouldBeEmpty()
    }

    @Test
    fun `GIVEN a HEARTBEAT showing an arm after the count WHEN an item is about to leave THEN stopped and cleared`() =
        testScope.runTest {
            answer = { message ->
                if (message is MissionCount) {
                    armed = true
                    publishVehicle()
                }
                vehicleUploads(message) ?: clearAccepted(message)
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = NotSentReason.Armed,
                vehicleMayHold = OnBoardMission.Cleared,
                clear = MissionClear.Cleared,
            )
            sent shouldBeEqualTo listOf(COUNT, CLEAR)
        }

    @Tag("REQ-052")
    @Test
    fun `GIVEN ON_GROUND and home slowed by the count WHEN the transfer outlasts them THEN every item goes`() =
        testScope.runTest {
            answerDelay = SLOW_ANSWER
            answer = { message ->
                if (message is MissionCount) slowedByTransfer = true
                vehicleUploads(message)
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.Accepted
            sent shouldBeEqualTo listOf<MavlinkMessage>(COUNT) + PLAN_ITEMS
        }

    @Tag("REQ-052")
    @Test
    fun `GIVEN the vehicle in the air WHEN uploaded THEN no count leaves and not landed is the reason`() =
        testScope.runTest {
            landed = LandedState.IN_AIR
            delay(STREAM_PERIOD)

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.NotLanded))
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN the operator stops before the upload's job has run WHEN it runs THEN nothing leaves`() =
        testScope.runTest {
            val upload = async(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            repository.stop()

            val result = upload.await()

            result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.StoppedByOperator))
            sent.shouldBeEmpty()
        }

    @Tag("REQ-052")
    @Test
    fun `GIVEN a count that arrived but went unanswered WHEN sent again with streams slowed THEN it goes on`() =
        testScope.runTest {
            var counts = 0
            answer = { message ->
                when {
                    message is MissionCount && counts++ == 0 -> null.also { slowedByTransfer = true }
                    else -> vehicleUploads(message)
                }
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.Accepted
            sent shouldBeEqualTo listOf<MavlinkMessage>(COUNT, COUNT) + PLAN_ITEMS
        }

    @Tag("REQ-051")
    @Test
    fun `GIVEN the route held after the count WHEN the vehicle asks from its address THEN the request is dropped`() =
        testScope.runTest {
            answer = { message ->
                if (message is MissionCount) route = CommandRoute.Closed(NotSentReason.RouteChanged)
                vehicleUploads(message)
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = NotSentReason.RouteChanged,
                vehicleMayHold = OnBoardMission.PreviousCut(count = 4),
                clear = MissionClear.NotSent(NotSentReason.RouteChanged),
            )
        }

    @ParameterizedTest(name = "{0}")
    @MethodSource("strangers")
    fun `GIVEN requests that are not this upload's WHEN uploading THEN none is answered`(request: ReceivedMessage) =
        testScope.runTest {
            answer = { message -> if (message is MissionCount) STRANGER_MARK else clearAccepted(message) }
            stranger = request

            val result = repository.upload(KEY, ROUTE)

            sent.filterIsInstance<MissionItemInt>().shouldBeEmpty()
            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = null,
                vehicleMayHold = OnBoardMission.Cleared,
                clear = MissionClear.Cleared,
            )
        }

    @ParameterizedTest(name = "{0}")
    @MethodSource("strangers")
    fun `GIVEN a clear's ACCEPTED that is not this upload's WHEN clearing THEN it never says cleared`(
        request: ReceivedMessage,
    ) = testScope.runTest {
        answer = { message ->
            when (message) {
                is MissionItemInt -> if (message.seq == 1) ack(MAV_MISSION_ERROR) else vehicleUploads(message)
                is MissionClearAll -> STRANGER_MARK
                else -> vehicleUploads(message)
            }
        }
        stranger = request.withMessage(ack(MAV_MISSION_ACCEPTED))

        val result = repository.upload(KEY, ROUTE)

        (result as UploadResult.Rejected).clear shouldBeEqualTo MissionClear.NoAnswer(stoppedBy = null)
        ended shouldBeEqualTo listOf(true)
    }

    @Test
    fun `GIVEN the operator stops an upload WHEN it is transferring THEN no answer with the stop, then cleared`() =
        testScope.runTest {
            answer = { message ->
                if (message is MissionItemInt && message.seq == 1) repository.stop()
                vehicleUploads(message) ?: clearAccepted(message)
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = NotSentReason.StoppedByOperator,
                vehicleMayHold = OnBoardMission.Cleared,
                clear = MissionClear.Cleared,
            )
        }

    @Test
    fun `GIVEN a clear sent WHEN the operator stops it THEN it keeps waiting for its answer`() = testScope.runTest {
        answer = { message ->
            when (message) {
                is MissionItemInt -> if (message.seq == 1) ack(MAV_MISSION_ERROR) else vehicleUploads(message)
                is MissionClearAll -> null.also { repository.stop() }
                else -> vehicleUploads(message)
            }
        }
        launch {
            delay(CLEAR_ANSWER_AT)
            vehicleSendsNow(ack(MAV_MISSION_ACCEPTED))
        }

        val result = repository.upload(KEY, ROUTE)

        (result as UploadResult.Rejected).clear shouldBeEqualTo MissionClear.Cleared
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("linkStops")
    fun `GIVEN the link, the session or the key ending mid-upload WHEN it stops THEN no clear goes after it`(
        stop: String,
        stopReason: NotSentReason,
    ) = testScope.runTest {
        answer = { message ->
            if (message is MissionItemInt && message.seq == 1) endLink(stop)
            vehicleUploads(message)
        }

        val result = repository.upload(KEY, ROUTE)

        (result as UploadResult.NoAnswer).stoppedBy shouldBeEqualTo stopReason
        sent.filterIsInstance<MissionClearAll>().shouldBeEmpty()
    }

    @Test
    fun `GIVEN the caller cancelled WHEN the upload goes on THEN it ends in its result and only then frees the link`() =
        testScope.runTest {
            val caller = async(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            caller.cancel()

            delay(LONG_AFTER)

            sent shouldBeEqualTo listOf<MavlinkMessage>(COUNT) + PLAN_ITEMS
            ended shouldBeEqualTo listOf(false)
        }

    @Tag("REQ-056")
    @Test
    fun `GIVEN a stale ACCEPTED of the mission after item 1 WHEN uploading THEN every item still goes`() =
        testScope.runTest {
            answer = { message ->
                if (message is MissionItemInt &&
                    message.seq == 1
                ) {
                    vehicleSends(ack(MAV_MISSION_ACCEPTED), STALE_ACK_DELAY)
                }
                vehicleUploads(message)
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.Accepted
            sent shouldBeEqualTo listOf<MavlinkMessage>(COUNT) + PLAN_ITEMS
        }

    @Test
    fun `GIVEN an upload WHEN the vehicle asks for each item THEN its progress counts them, then ends`() =
        testScope.runTest {
            val states = mutableListOf<UploadState?>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.state.toList(states) }
            delay(1)

            val result = repository.upload(KEY, ROUTE)

            delay(1)
            states shouldBeEqualTo listOf(
                null,
                running(UploadProgress.Starting),
                running(UploadProgress.Item(number = 1, count = 3)),
                running(UploadProgress.Item(number = 2, count = 3)),
                running(UploadProgress.Item(number = 3, count = 3)),
                UploadState.Ended(KEY, ROUTE, result),
            )
        }

    @Test
    fun `GIVEN an upload stopped in mid transfer WHEN it ends THEN it says stopping, then clearing`() =
        testScope.runTest {
            val progress = mutableListOf<UploadProgress>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                repository.state.collect { state -> (state as? UploadState.Running)?.let { progress += it.progress } }
            }
            answer = { message ->
                if (message is MissionItemInt && message.seq == 1) repository.stop()
                vehicleUploads(message) ?: clearAccepted(message)
            }

            val result = repository.upload(KEY, ROUTE)

            repository.state.value shouldBeEqualTo UploadState.Ended(KEY, ROUTE, result)
            progress.takeLast(2) shouldBeEqualTo listOf(UploadProgress.Stopping, UploadProgress.Clearing)
        }

    @Test
    fun `GIVEN the caller gone WHEN the upload ends THEN its result is kept, published before the link is freed`() =
        testScope.runTest {
            val caller = async(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            caller.cancel()

            delay(LONG_AFTER)

            repository.state.value shouldBeEqualTo UploadState.Ended(KEY, ROUTE, UploadResult.Accepted)
            stateAtRelease shouldBeEqualTo repository.state.value
        }

    @Test
    fun `GIVEN an upload running WHEN another is refused THEN the running one still shows`() = testScope.runTest {
        answer = { null }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
        admitted = false

        val result = repository.upload(KEY, ROUTE)

        result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Busy))
        repository.state.value shouldBeEqualTo running(UploadProgress.Starting)
    }

    @Test
    fun `GIVEN a result WHEN the operator dismisses it THEN it is forgotten`() = testScope.runTest {
        repository.upload(KEY, ROUTE)

        repository.dismiss(repository.state.value as UploadState.Ended)

        repository.state.value shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a partial mission, then an upload that changes nothing WHEN each is dismissed THEN the warning stays`() =
        testScope.runTest {
            val partial = uploadLeavingPartial()
            repository.dismiss(partial)
            val kept = repository.state.value
            repository.stopAtOnce()
            repository.upload(KEY, ROUTE)

            repository.dismiss(repository.state.value as UploadState.Ended)
            val result = repository.state.value

            kept shouldBeEqualTo partial
            result shouldBeEqualTo UploadState.Ended(KEY, ROUTE, STOPPED_AT_ONCE, earlier = listOf(partial))
        }

    @Test
    fun `GIVEN a newer upload running WHEN the operator dismisses the last result THEN the running one stays`() =
        testScope.runTest {
            repository.upload(KEY, ROUTE)
            val last = repository.state.value as UploadState.Ended
            answer = { null }
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }

            repository.dismiss(last)

            repository.state.value shouldBeEqualTo running(UploadProgress.Starting)
        }

    @Test
    fun `GIVEN a partial mission not cleared WHEN later uploads change nothing THEN its failure is still kept`() =
        testScope.runTest {
            val partial = uploadLeavingPartial()
            repository.stopAtOnce()

            val result = List(2) {
                repository.upload(KEY, ROUTE)
                repository.state.value
            }

            result shouldBeEqualTo List(2) { UploadState.Ended(KEY, ROUTE, STOPPED_AT_ONCE, earlier = listOf(partial)) }
        }

    @Test
    fun `GIVEN a partial mission not cleared WHEN a later upload is accepted THEN its failure is forgotten`() =
        testScope.runTest {
            uploadLeavingPartial()
            answer = ::vehicleUploads

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.Accepted
            repository.state.value shouldBeEqualTo UploadState.Ended(KEY, ROUTE, UploadResult.Accepted)
        }

    @Test
    fun `GIVEN a partial mission WHEN the next upload runs THEN every state of it keeps the warning until accepted`() =
        testScope.runTest {
            val partial = uploadLeavingPartial()
            answer = ::vehicleUploads
            val states = mutableListOf<UploadState?>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.state.toList(states) }
            delay(1)

            repository.upload(KEY, ROUTE)
            delay(1)
            val result = states.filterIsInstance<UploadState.Running>()

            result.map { it.progress } shouldBeEqualTo
                listOf(UploadProgress.Starting) + (1..3).map { UploadProgress.Item(number = it, count = 3) }
            result.map { it.unresolved }.distinct() shouldBeEqualTo listOf(listOf(partial))
            repository.state.value?.unresolved.orEmpty().shouldBeEmpty()
        }

    @Test
    fun `GIVEN every gate open WHEN asked for a refusal THEN there is none, and nothing leaves`() = testScope.runTest {
        val route = ROUTE

        val result = repository.refusalNow(KEY, route)

        result shouldBeEqualTo null
        sent.shouldBeEmpty()
        repository.state.value shouldBeEqualTo null
        readNotices.shouldBeEmpty()
        admissions shouldBeEqualTo 0
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusals")
    fun `GIVEN one gate closed WHEN asked for a refusal THEN it says why, as the upload would`(
        gate: String,
        reason: NotSentReason,
    ) = testScope.runTest {
        when (gate) {
            "link" -> route = CommandRoute.Closed(NotSentReason.LinkLost)
            "key" -> currentKey = KEY.copy(connection = KEY.connection + 1)
            "armed" -> armed = true
            "in the air" -> landed = LandedState.IN_AIR
            "busy" -> admitted = false
        }
        delay(STREAM_PERIOD)
        val uploaded = repository.upload(KEY, ROUTE)

        val result = repository.refusalNow(KEY, ROUTE)

        result shouldBeEqualTo UploadNotSentReason.Refused(reason)
        uploaded shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(reason))
    }

    @Tag("REQ-055")
    @Test
    fun `GIVEN home slowed past 3 s by a transfer WHEN asked during it THEN the route still cannot be judged`() =
        testScope.runTest {
            answer = { null.also { slowedByTransfer = true } }
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { repository.upload(KEY, ROUTE) }
            delay(HOME_TOO_OLD)

            val result = repository.refusalNow(KEY, ROUTE)

            result shouldBeEqualTo
                UploadNotSentReason.NotValid(RouteVerdict.NotJudged(NotJudgedReason.STALE_HOME))
        }

    @Test
    fun `GIVEN an armed vehicle and a command waiting WHEN asked for a refusal THEN busy, as the upload says`() =
        testScope.runTest {
            armed = true
            admitted = false
            delay(STREAM_PERIOD)
            val uploaded = repository.upload(KEY, ROUTE)

            val result = repository.refusalNow(KEY, ROUTE)

            result shouldBeEqualTo UploadNotSentReason.Refused(NotSentReason.Busy)
            uploaded shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.Busy))
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a key action running WHEN asked for a refusal and uploading THEN the key change is the reason`() =
        testScope.runTest {
            admitted = false
            refusedFor = NotSentReason.KeyChanging
            delay(STREAM_PERIOD)
            val uploaded = repository.upload(KEY, ROUTE)

            val result = repository.refusalNow(KEY, ROUTE)

            result shouldBeEqualTo UploadNotSentReason.Refused(NotSentReason.KeyChanging)
            uploaded shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.KeyChanging))
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN an operator stopping as soon as the upload shows WHEN uploading THEN nothing leaves`() =
        testScope.runTest {
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                repository.state.first { it is UploadState.Running }
                repository.stop()
            }

            val result = repository.upload(KEY, ROUTE)

            result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.StoppedByOperator))
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN an item asked for again WHEN uploading THEN the progress never goes back`() = testScope.runTest {
        val items = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            repository.state.collect { state ->
                ((state as? UploadState.Running)?.progress as? UploadProgress.Item)?.let { items += it.number }
            }
        }
        var repeated = false
        answer = { message ->
            if (message is MissionItemInt && message.seq == 2 && !repeated) {
                repeated = true
                request(seq = 1)
            } else {
                vehicleUploads(message)
            }
        }

        val result = repository.upload(KEY, ROUTE)

        result shouldBeEqualTo UploadResult.Accepted
        sent.count { it is MissionItemInt && it.seq == 1 } shouldBeEqualTo 2
        items shouldBeEqualTo listOf(1, 2, 3)
    }

    @Test
    fun `GIVEN an upload that breaks WHEN it ends without a result THEN it never stays running and frees the link`() =
        testScope.runTest {
            coEvery { sender.sendMission(any(), any()) } throws IllegalStateException()

            val result = runCatching { repository.upload(KEY, ROUTE) }

            result.isFailure shouldBeEqualTo true
            repository.state.value shouldBeEqualTo null
            ended shouldBeEqualTo listOf(false)
            readNotices shouldBeEqualTo listOf("started", "ended")
        }

    @Test
    fun `GIVEN a partial mission not cleared WHEN the next upload breaks THEN its failure is still kept`() =
        testScope.runTest {
            val partial = uploadLeavingPartial()
            coEvery { sender.sendMission(any(), any()) } throws IllegalStateException()

            val result = runCatching { repository.upload(KEY, ROUTE) }

            result.isFailure shouldBeEqualTo true
            repository.state.value shouldBeEqualTo partial
        }

    /** The vehicle goes silent after item 1 and answers no clear. */
    private suspend fun uploadLeavingPartial(): UploadState.Ended {
        answer = { message -> if (message is MissionItemInt && message.seq >= 1) null else vehicleUploads(message) }
        repository.upload(KEY, ROUTE).leavesUnknownMission shouldBeEqualTo true
        return repository.state.value as UploadState.Ended
    }

    /** Stops each upload as soon as it shows: nothing of it leaves. */
    private fun DefaultRouteUploadRepository.stopAtOnce() {
        testScope.backgroundScope.launch(UnconfinedTestDispatcher(testScope.testScheduler)) {
            state.collect { if (it is UploadState.Running) stop() }
        }
    }

    private fun running(progress: UploadProgress) = UploadState.Running(KEY, ROUTE, progress)

    /** ArduCopter's side: the next item asked for after a count or an item, ACCEPTED after the last. */
    private fun vehicleUploads(message: MavlinkMessage): MavlinkMessage? = when (message) {
        is MissionCount -> request(seq = 0)

        is MissionItemInt ->
            if (message.seq <
                PLAN_ITEMS.lastIndex
            ) {
                request(message.seq + 1)
            } else {
                ack(MAV_MISSION_ACCEPTED)
            }

        else -> null
    }

    private fun clearAccepted(message: MavlinkMessage): MavlinkMessage? =
        if (message is MissionClearAll) ack(MAV_MISSION_ACCEPTED) else null

    private fun TestScope.vehicleSends(message: MavlinkMessage, after: Long = answerDelay) {
        backgroundScope.launch {
            delay(after)
            if (message === STRANGER_MARK) stranger?.let { messages.emit(it) } else vehicleSendsNow(message)
        }
    }

    private suspend fun vehicleSendsNow(message: MavlinkMessage) {
        messages.emit(ReceivedMessage(SYSTEM.value, AUTOPILOT, message, VEHICLE_ADDRESS, sessions.value))
    }

    /** As the link ends in the app: LOST, a replay or a new session also moves the key; a reboot moves only the key. */
    private fun endLink(stop: String) {
        when (stop) {
            "LOST" -> {
                link = VehicleLink.LOST
                publishVehicle()
                route = CommandRoute.Closed(NotSentReason.LinkLost)
            }

            "replay" -> {
                sessions.value = REPLAY_SESSION
                route = CommandRoute.Closed(NotSentReason.Replay)
            }

            "new session" -> sessions.value = SessionId(DataOrigin.LIVE, epoch = 2)
        }
        currentKey = KEY.copy(connection = KEY.connection + 1)
        commandKey.value = currentKey
    }
    private fun TestScope.vehicleStreams() {
        backgroundScope.launch {
            while (true) {
                publishVehicle()
                if (!slowedByTransfer) {
                    val now = clock.markNow()
                    telemetry.value = mapOf(
                        SYSTEM to Telemetry(DataOrigin.LIVE, home = Timed(HOME, now), landed = Timed(landed, now)),
                    )
                }
                delay(STREAM_PERIOD)
            }
        }
    }

    private fun publishVehicle() {
        val heartbeat = if (link == VehicleLink.LOST) vehicles.value[SYSTEM]?.lastHeartbeat else null
        vehicles.value = mapOf(
            SYSTEM to Vehicle(
                state = VehicleState(SYSTEM, VehicleType.COPTER, LOITER, armed),
                link = link,
                lastHeartbeat = heartbeat ?: clock.markNow(),
                origin = DataOrigin.LIVE,
            ),
        )
    }

    private companion object {
        val STOPPED_AT_ONCE =
            UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.StoppedByOperator))
        const val AUTOPILOT = 1
        const val MAV_MISSION_ACCEPTED = 0
        const val MAV_MISSION_ERROR = 1
        const val ANSWER_DELAY = 50L
        val READ_WAIT = 1_300.milliseconds
        const val ARM_DURING_WAIT = 1_000L
        const val STALE_ACK_DELAY = 20L
        const val STREAM_PERIOD = 250L
        const val SLOW_ANSWER = 1_000L
        const val CLEAR_ANSWER_AT = 2_000L
        const val LONG_AFTER = 60_000L
        const val HOME_TOO_OLD = 3_250L
        val TOKEN = Any()
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val LOITER = FlightMode.Named("Loiter")
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_555)
        val OTHER_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_556)
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
        val ROUTE = Route(
            listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(-35.3629015, 149.1652412, altitudeMetres = 20.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
        val PLAN_ITEMS = checkNotNull(missionPlanOf(GatedUpload(KEY, ROUTE, HOME, VEHICLE_ADDRESS))).items
        val COUNT = MissionCount(targetSystem = 1, targetComponent = 1, count = 4, missionType = 0, opaqueId = 0)
        val CLEAR = MissionClearAll(targetSystem = 1, targetComponent = 1, missionType = 0)

        /** Stands for the test's stranger message: the vehicle sends it instead of its own answer. */
        val STRANGER_MARK: MavlinkMessage = MissionClearAll(targetSystem = 0, targetComponent = 0, missionType = 255)

        fun request(seq: Int) = MissionRequest(targetSystem = 255, targetComponent = 190, seq = seq, missionType = 0)

        fun ack(type: Int) =
            MissionAck(targetSystem = 255, targetComponent = 190, type = type, missionType = 0, opaqueId = 0)

        /** Each differs from the vehicle's own request for item 0 in one thing only. */
        @JvmStatic
        fun strangers(): List<Named<ReceivedMessage>> {
            val own = ReceivedMessage(SYSTEM.value, AUTOPILOT, request(seq = 0), VEHICLE_ADDRESS, FIRST_SESSION)
            return listOf(
                named("another session", own.copy(session = SessionId(DataOrigin.LIVE, epoch = 2))),
                named("another system", own.copy(systemId = 2)),
                named("another component", own.copy(componentId = 2)),
                named("another address", own.copy(sender = OTHER_ADDRESS)),
                named("another GCS's system", own.withMessage(request(0).copy(targetSystem = 254))),
                named("another GCS's component", own.withMessage(request(0).copy(targetComponent = 191))),
            )
        }

        @JvmStatic
        fun refusals(): List<Array<Any>> = listOf(
            arrayOf("link", NotSentReason.LinkLost),
            arrayOf("key", NotSentReason.KeyChanged),
            arrayOf("armed", NotSentReason.Armed),
            arrayOf("in the air", NotSentReason.NotLanded),
            arrayOf("busy", NotSentReason.Busy),
        )

        @JvmStatic
        fun linkStops(): List<Array<Any>> = listOf(
            arrayOf("LOST", NotSentReason.LinkLost),
            arrayOf("replay", NotSentReason.Replay),
            arrayOf("new session", NotSentReason.LinkLost),
            arrayOf("key", NotSentReason.KeyChanged),
        )

        /** [this] carrying [message] instead, with the same targets as its own when it is an ACK. */
        fun ReceivedMessage.withMessage(message: MavlinkMessage): ReceivedMessage {
            val own = this.message as MissionRequest
            val retargeted = if (message is MissionAck) {
                message.copy(targetSystem = own.targetSystem, targetComponent = own.targetComponent)
            } else {
                message
            }
            return copy(message = retargeted)
        }
    }
}
