package com.owindev.gcs.data.vehicle.mission

import android.util.Log
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestList
import com.owindev.gcs.data.vehicle.command.CommandKeys
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.amshove.kluent.shouldNotBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Named
import org.junit.jupiter.api.Named.named
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

/**
 * When the mission is read, in virtual time, with a mocked sender that reads the route as the real one does under its
 * lock, and a vehicle on a hand-fed link: 20 ms after each request it answers from its autopilot (1/1) to this GCS
 * (255/190) with a take off and an RTL after home, as ArduCopter would.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-058")
internal class DefaultMissionReadRepositoryTest {

    private val testScope = TestScope()
    private val clock = testScope.testScheduler.timeSource
    private val sender: GcsMessageSender = mockk()
    private val session: LinkSession = mockk()
    private val messages = MutableSharedFlow<ReceivedMessage>()
    private val sessions = MutableStateFlow(FIRST_SESSION)
    private val sent = mutableListOf<MavlinkMessage>()
    private var route: CommandRoute = CommandRoute.Open(VEHICLE_ADDRESS)
    private var currentKey: CommandKey? = KEY
    private val commandKey = MutableStateFlow<CommandKey?>(KEY)
    private val keys = object : CommandKeys {
        override val commandKey = this@DefaultMissionReadRepositoryTest.commandKey

        override val currentKey: CommandKey?
            get() = this@DefaultMissionReadRepositoryTest.currentKey

        override fun routeTo(systemId: SystemId): CommandRoute =
            if (systemId == SYSTEM) route else CommandRoute.Closed(NotSentReason.NotActiveVehicle)
    }
    private var answer: (MavlinkMessage) -> MavlinkMessage? = ::vehicleAnswers
    private var beforeRoute: (MavlinkMessage) -> Unit = {}
    private var stranger: ((ReceivedMessage) -> ReceivedMessage)? = null
    private val shownWhenMarked = mutableListOf<MissionRead>()

    /** Runs as the repository logs a complete read: after the download returned, before its result is published. */
    private var onReport: () -> Unit = {}

    /** Notes what is shown at each mark, a read's start included: a value replaced at once is seen there. */
    private val markingClock = object : TimeSource.WithComparableMarks {
        override fun markNow(): ComparableTimeMark =
            clock.markNow().also { if (::repository.isInitialized) shownWhenMarked += repository.read.value }
    }

    private lateinit var repository: DefaultMissionReadRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.i(any(), any<String>()) } answers {
            onReport()
            0
        }
        every { Log.w(any(), any<String>()) } returns 0
        every { session.messages } returns messages
        every { session.session } returns sessions
        coEvery { sender.sendMission(any(), any()) } coAnswers {
            val message = firstArg<MavlinkMessage>()
            beforeRoute(message)
            when (val open = secondArg<() -> CommandRoute>()()) {
                is CommandRoute.Closed -> CommandSendResult.NotSent(open.reason)

                is CommandRoute.Open -> {
                    sent += message
                    answer(message)?.let { testScope.vehicleSends(it) }
                    CommandSendResult.Sent
                }
            }
        }
        repository = DefaultMissionReadRepository(
            keys = keys,
            sender = sender,
            session = session,
            runner = MissionReadRunner(clock),
            timeSource = markingClock,
            scope = testScope.backgroundScope,
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN a key WHEN started THEN the count and each item are asked for once and the mission read on it`() =
        testScope.runTest {
            val startedAt = clock.markNow()

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
            sent shouldBeEqualTo listOf(LIST, itemRequest(seq = 1), itemRequest(seq = 2), FINAL_ACK)
        }

    @Test
    fun `GIVEN no key WHEN started THEN the mission is not read and nothing leaves`() = testScope.runTest {
        commandKey.value = null

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.NotRead)
        sent.shouldBeEmpty()
    }

    @Tag("REQ-050")
    @Tag("REQ-051")
    @Test
    fun `GIVEN a mission read WHEN a new key comes THEN it is read again on the new key`() = testScope.runTest {
        readAfter(ONE_READ)
        val startedAt = clock.markNow()
        moveKey()

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Read(NEW_KEY, MISSION, startedAt)
        sent.count { it == LIST } shouldBeEqualTo 2
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a read asking WHEN a new key comes THEN the read is replaced and only the new one is published`() =
        testScope.runTest {
            readAfter(HALF_A_READ)
            moveKey()

            val result = readAfter(ONE_READ)

            (result as MissionRead.Read).key shouldBeEqualTo NEW_KEY
            sent.count { it == FINAL_ACK } shouldBeEqualTo 1
        }

    @Tag("REQ-037")
    @Test
    fun `GIVEN a mission read WHEN a replay starts THEN the mission is not read`() = testScope.runTest {
        readAfter(ONE_READ)
        commandKey.value = null

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.NotRead)
    }

    @Test
    fun `GIVEN a mission read WHEN read again THEN it is forgotten at once`() = testScope.runTest {
        readAfter(ONE_READ)

        repository.readAgain()
        val result = repository.read.value

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Reading)
    }

    @Test
    fun `GIVEN a mission read WHEN read again THEN it is downloaded again, dated at the new start`() =
        testScope.runTest {
            readAfter(ONE_READ)
            val startedAt = clock.markNow()
            repository.readAgain()

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
            sent.count { it == LIST } shouldBeEqualTo 2
        }

    @Test
    fun `GIVEN a silent vehicle WHEN read THEN it fails without answer after the count's attempts`() =
        testScope.runTest {
            answer = { null }

            val result = readAfter(SILENT_READ)

            result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NoAnswer))
            sent shouldBeEqualTo List(ATTEMPTS) { LIST }
        }

    @Test
    fun `GIVEN a failed read WHEN 10 s pass THEN the vehicle is asked again`() = testScope.runTest {
        answer = { null }

        val result = readAfter(SILENT_READ + RETRY_AFTER)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Reading)
        sent shouldBeEqualTo List(ATTEMPTS + 1) { LIST }
    }

    @Test
    fun `GIVEN a failed read WHEN just under 10 s pass THEN the vehicle is not asked again yet`() = testScope.runTest {
        answer = { null }

        val result = readAfter(SILENT_READ + RETRY_AFTER - RETRY_EDGE)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NoAnswer))
        sent shouldBeEqualTo List(ATTEMPTS) { LIST }
    }

    @Test
    fun `GIVEN a mission read WHEN long after THEN it is not read again`() = testScope.runTest {
        val startedAt = clock.markNow()

        val result = readAfter(LONG_AFTER)

        result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
        sent.count { it == LIST } shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN a silent vehicle WHEN 5 reads in a row failed THEN no more is asked for`() = testScope.runTest {
        answer = { null }

        val result = readAfter(LONG_AFTER)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NoAnswer))
        sent.count { it == LIST } shouldBeEqualTo ATTEMPTS * MAX_FAILURES
    }

    @Test
    fun `GIVEN 5 failed reads WHEN read again THEN the vehicle is asked again`() = testScope.runTest {
        answer = { null }
        readAfter(LONG_AFTER)
        answer = ::vehicleAnswers
        val startedAt = clock.markNow()
        repository.readAgain()

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN the link lost WHEN read THEN nothing leaves, nothing is listened to, and the link is the reason`() =
        testScope.runTest {
            route = CommandRoute.Closed(NotSentReason.LinkLost)

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo
                MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NotSent(NotSentReason.LinkLost)))
            sent.shouldBeEmpty()
            messages.subscriptionCount.value shouldBeEqualTo 0
        }

    @Tag("REQ-050")
    @Test
    fun `GIVEN a request waiting for the sender's lock WHEN the key moves meanwhile THEN it never leaves`() =
        testScope.runTest {
            beforeRoute = { message -> if (message is MissionRequestInt) currentKey = NEW_KEY }

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo
                MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NotSent(NotSentReason.KeyChanged)))
            sent shouldBeEqualTo listOf(LIST)
        }

    @Tag("REQ-043")
    @Test
    fun `GIVEN a request waiting for the sender's lock WHEN the vehicle's address changes THEN it never leaves`() =
        testScope.runTest {
            beforeRoute = { message -> if (message is MissionRequestInt) route = CommandRoute.Open(OTHER_ADDRESS) }

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo
                MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NotSent(NotSentReason.RouteChanged)))
            sent shouldBeEqualTo listOf(LIST)
        }

    @ParameterizedTest(name = "{0}")
    @MethodSource("strangers")
    fun `GIVEN answers that are not this read's WHEN read THEN none counts and it fails without answer`(
        change: (ReceivedMessage) -> ReceivedMessage,
    ) = testScope.runTest {
        stranger = change

        val result = readAfter(SILENT_READ)

        result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Failed(ReadFailure.NoAnswer))
    }

    @Test
    fun `GIVEN a read asking WHEN an upload is admitted THEN it waits a whole answer wait, the mission uploading`() =
        testScope.runTest {
            readAfter(HALF_A_READ)

            val result = repository.uploadStarted()

            result shouldBeEqualTo ANSWER_WAIT
            repository.read.value shouldBeEqualTo MissionRead.Unknown(UnknownReason.Uploading)
        }

    @Test
    fun `GIVEN a read ended by a refusal right after a request WHEN an upload is admitted THEN it waits the rest`() =
        testScope.runTest {
            answer = { message -> if (message is MissionRequestInt) REFUSAL else vehicleAnswers(message) }
            readAfter(ONE_READ)

            val result = repository.uploadStarted()

            result shouldBeEqualTo ANSWER_WAIT - (ONE_READ - ANSWER_DELAY).milliseconds
        }

    @Test
    fun `GIVEN a complete read WHEN an upload is admitted THEN it waits for its last item's answer, never its ACK's`() =
        testScope.runTest {
            readAfter(ONE_READ)

            val result = repository.uploadStarted()

            result shouldBeEqualTo ANSWER_WAIT - (ONE_READ - LAST_ITEM_ASKED_AT).milliseconds
        }

    @Test
    fun `GIVEN no read ever asked WHEN an upload is admitted THEN it waits nothing`() = testScope.runTest {
        commandKey.value = null
        readAfter(ONE_READ)

        val result = repository.uploadStarted()

        result shouldBeEqualTo Duration.ZERO
    }

    @Test
    fun `GIVEN read again as a read returns WHEN its mission is due THEN it is never shown`() = testScope.runTest {
        val firstStart = clock.markNow()
        onReport = {
            onReport = {}
            repository.readAgain()
        }

        val result = readAfter(ONE_READ)

        (result as MissionRead.Read).startedAt shouldNotBeEqualTo firstStart
        shownWhenMarked.filterIsInstance<MissionRead.Read>().shouldBeEmpty()
    }

    @Tag("REQ-050")
    @Test
    fun `GIVEN the key moved as the final ACK waits for the lock WHEN the read ends THEN it is not shown`() =
        testScope.runTest {
            beforeRoute = { message -> if (message is MissionAck) currentKey = NEW_KEY }

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Reading)
        }

    @Test
    fun `GIVEN a request waiting for the sender's lock WHEN an upload is admitted meanwhile THEN it never leaves`() =
        testScope.runTest {
            beforeRoute = { message -> if (message is MissionRequestInt) repository.uploadStarted() }

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Uploading)
            sent shouldBeEqualTo listOf(LIST)
        }

    @Test
    fun `GIVEN an upload running WHEN read again or a new key comes THEN nothing is asked for until it ends`() =
        testScope.runTest {
            readAfter(ONE_READ)
            repository.uploadStarted()
            repository.readAgain()
            moveKey()

            val result = readAfter(ONE_READ)

            result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Uploading)
            sent.count { it == LIST } shouldBeEqualTo 1
        }

    @Test
    fun `GIVEN an upload running WHEN it ends THEN the mission is read again`() = testScope.runTest {
        readAfter(ONE_READ)
        repository.uploadStarted()
        runCurrent()
        val startedAt = clock.markNow()
        repository.uploadEnded()

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
        sent.count { it == LIST } shouldBeEqualTo 2
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN an upload running WHEN it ends THEN the vehicle is asked at once, within a clear's late window`() =
        testScope.runTest {
            readAfter(ONE_READ)
            repository.uploadStarted()
            runCurrent()
            repository.uploadEnded()

            val result = readAfter(millis = 0)

            result shouldBeEqualTo MissionRead.Unknown(UnknownReason.Reading)
            sent.count { it == LIST } shouldBeEqualTo 2
            repository.downloading.value shouldBeEqualTo true
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a read asking WHEN it returns THEN it no longer downloads`() = testScope.runTest {
        readAfter(millis = 0)
        val asking = repository.downloading.value

        val result = readAfter(ONE_READ)

        asking shouldBeEqualTo true
        result.shouldBeInstanceOf<MissionRead.Read>()
        repository.downloading.value shouldBeEqualTo false
    }

    @Test
    fun `GIVEN 5 failed reads WHEN an upload ends THEN the vehicle is asked again`() = testScope.runTest {
        answer = { null }
        readAfter(LONG_AFTER)
        answer = ::vehicleAnswers
        val startedAt = clock.markNow()
        repository.uploadStarted()
        runCurrent()
        repository.uploadEnded()

        val result = readAfter(ONE_READ)

        result shouldBeEqualTo MissionRead.Read(KEY, MISSION, startedAt)
    }

    /** Starts the read-back if it has not started, then lets [millis] pass. */
    private fun TestScope.readAfter(millis: Long): MissionRead {
        repository.read
        runCurrent()
        advanceTimeBy(millis)
        runCurrent()
        return repository.read.value
    }

    /** As a reboot, a LOST, a new session or an accepted address move it. */
    private fun moveKey() {
        currentKey = NEW_KEY
        commandKey.value = NEW_KEY
    }

    /** ArduCopter's side of the download: home, a take off and an RTL. */
    private fun vehicleAnswers(message: MavlinkMessage): MavlinkMessage? = when (message) {
        is MissionRequestList -> MissionCount(255, 190, count = ITEMS.size + 1, missionType = 0, opaqueId = 0)
        is MissionRequestInt -> ITEMS.getOrNull(message.seq - 1)
        else -> null
    }

    private fun TestScope.vehicleSends(message: MavlinkMessage) {
        backgroundScope.launch {
            delay(ANSWER_DELAY)
            val received = ReceivedMessage(SYSTEM.value, AUTOPILOT, message, VEHICLE_ADDRESS, sessions.value)
            messages.emit(stranger?.invoke(received) ?: received)
        }
    }

    private companion object {
        const val AUTOPILOT = 1
        const val MAV_FRAME_GLOBAL = 0
        const val MAV_FRAME_GLOBAL_RELATIVE_ALT = 3
        const val MAV_CMD_NAV_TAKEOFF = 22
        const val MAV_CMD_NAV_RETURN_TO_LAUNCH = 20
        const val ATTEMPTS = 3
        const val MAX_FAILURES = 5
        const val ANSWER_DELAY = 20L

        /** The second item is asked for once the first came, two answers after the count was asked for. */
        const val LAST_ITEM_ASKED_AT = 2 * ANSWER_DELAY
        const val MAV_MISSION_ERROR = 1
        val ANSWER_WAIT = 1.5.seconds
        val REFUSAL = MissionAck(
            targetSystem = 255,
            targetComponent = 190,
            type = MAV_MISSION_ERROR,
            missionType = 0,
            opaqueId = 0,
        )
        const val HALF_A_READ = 30L
        const val ONE_READ = 200L
        const val SILENT_READ = 4_600L
        const val RETRY_AFTER = 10_000L
        const val RETRY_EDGE = 200L
        const val LONG_AFTER = 120_000L
        val SYSTEM = SystemId(1)
        val KEY = CommandKey(SYSTEM, connection = 7)
        val NEW_KEY = KEY.copy(connection = 8)
        val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_555)
        val OTHER_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_556)
        val LIST = MissionRequestList(targetSystem = 1, targetComponent = 1, missionType = 0)
        val FINAL_ACK = MissionAck(targetSystem = 1, targetComponent = 1, type = 0, missionType = 0, opaqueId = 0)
        val ITEMS = listOf(
            item(seq = 1, frame = MAV_FRAME_GLOBAL_RELATIVE_ALT, command = MAV_CMD_NAV_TAKEOFF, z = 10f),
            item(seq = 2, frame = MAV_FRAME_GLOBAL, command = MAV_CMD_NAV_RETURN_TO_LAUNCH, z = 0f),
        )
        val MISSION = VehicleMission.Items(
            listOf(
                VehicleItem.Known(RouteItem.TakeOff(altitudeMetres = 10.0)),
                VehicleItem.Known(RouteItem.ReturnToLaunch),
            ),
        )

        fun itemRequest(seq: Int) = MissionRequestInt(targetSystem = 1, targetComponent = 1, seq = seq, missionType = 0)

        fun item(seq: Int, frame: Int, command: Int, z: Float) = MissionItemInt(
            targetSystem = 255,
            targetComponent = 190,
            seq = seq,
            frame = frame,
            command = command,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = 0,
            y = 0,
            z = z,
            missionType = 0,
        )

        /** Each changes the vehicle's own count, its first answer, in one thing only. */
        @JvmStatic
        fun strangers(): List<Named<(ReceivedMessage) -> ReceivedMessage>> = listOf(
            named("another session") { it.copy(session = SessionId(DataOrigin.LIVE, epoch = 2)) },
            named("another system") { it.copy(systemId = 2) },
            named("another component") { it.copy(componentId = 2) },
            named("another address") { it.copy(sender = OTHER_ADDRESS) },
            named("another GCS's system") { it.copy(message = (it.message as MissionCount).copy(targetSystem = 254)) },
            named("another GCS's component") {
                it.copy(message = (it.message as MissionCount).copy(targetComponent = 191))
            },
        )
    }
}
