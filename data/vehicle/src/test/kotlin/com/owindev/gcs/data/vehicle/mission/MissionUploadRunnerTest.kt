package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.upload.BadRequest
import com.owindev.gcs.core.domain.route.upload.MissionClear
import com.owindev.gcs.core.domain.route.upload.MissionResult
import com.owindev.gcs.core.domain.route.upload.OnBoardMission
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout

/**
 * The waits of ADR 0010 in virtual time, with every answer kept off a timeout's edge (#36). The vehicle accepts each
 * clear unless a test says otherwise.
 */
// Real time, in a thread of its own: a broken condition can leave the runner looping without ever suspending, which no
// coroutine timeout interrupts; a healthy test takes milliseconds.
@Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-056")
class MissionUploadRunnerTest {

    private val items = listOf(home(), item(seq = 1), item(seq = 2))
    private val plan = requireNotNull(MissionUploadPlan.of(items))
    private val inputs = Channel<UploadInput>(Channel.UNLIMITED)
    private val sent = mutableListOf<Pair<Long, MavlinkMessage>>()
    private val scope = TestScope()

    private lateinit var runner: MissionUploadRunner

    @BeforeEach
    fun setUp() {
        runner = MissionUploadRunner(scope.testScheduler.timeSource)
    }

    @Test
    fun `GIVEN a vehicle asking for every item WHEN uploaded THEN each is sent once and the upload accepted`() =
        scope.runTest {
            val vehicle = answering { message ->
                when (message) {
                    is MissionCount -> listOf(request(seq = 0))
                    is MissionItemInt -> listOf(if (message.seq < 2) request(message.seq + 1) else ack(ACCEPTED))
                    else -> emptyList()
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.Accepted
            sent.map { it.second } shouldBeEqualTo listOf(plan.countMessage()) + items
        }

    @Test
    fun `GIVEN an item refused WHEN uploaded THEN each state is told as it is entered, but not the end`() =
        scope.runTest {
            val states = mutableListOf<MissionUploadMachine.State>()
            val vehicle = answering { message ->
                when (message) {
                    is MissionCount -> listOf(request(seq = 0))
                    is MissionItemInt -> listOf(if (message.seq < 1) request(message.seq + 1) else ack(ERROR))
                    else -> emptyList()
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs, states::add) }
            deferred.await()

            states shouldBeEqualTo listOf(
                MissionUploadMachine.State.SendingCount(attempt = 1),
                MissionUploadMachine.State.Transferring(highest = 0, sent = true),
                MissionUploadMachine.State.Transferring(highest = 1, sent = true),
                MissionUploadMachine.State.Clearing(
                    attempt = 1,
                    result = rejected(MissionResult.ERROR, partial(1..1)),
                ),
            )
        }

    @Test
    fun `GIVEN a silent vehicle WHEN uploaded THEN counts at 0, 1,5 and 3 s and no answer at 12 s`() = scope.runTest {
        val vehicle = answering { emptyList() }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
        val result = deferred.await()

        result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3)))
        sent.map { it.first } shouldBeEqualTo listOf(0L, 1_500L, 3_000L, 12_000L)
        currentTime shouldBeEqualTo 12_000L + VEHICLE_DELAY
    }

    @Test
    fun `GIVEN telemetry every 0,5 s and no request WHEN uploaded THEN telemetry restarts no wait`() = scope.runTest {
        val vehicle = answering { emptyList() }
        launch {
            repeat(TELEMETRY_FRAMES) {
                inputs.send(UploadInput.Received(MavlinkMessage.MissionItemReached(seq = 1)))
                delay(500)
            }
        }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
        val result = deferred.await()

        result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3)))
        currentTime shouldBeEqualTo 12_000L + VEHICLE_DELAY
    }

    @Test
    fun `GIVEN item 0 asked for then telemetry only WHEN uploaded THEN no answer 9 s after the request`() =
        scope.runTest {
            val vehicle = askingForItem0Only()
            launch {
                repeat(TELEMETRY_FRAMES) {
                    delay(500)
                    inputs.send(UploadInput.Received(MavlinkMessage.ExtendedSysState(0, 1)))
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, partial(0..1)))
            currentTime shouldBeEqualTo VEHICLE_DELAY + 9_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN item 0 sent and INVALID_SEQUENCE at 4 s WHEN uploaded THEN the wait restarts and ends at 13 s`() =
        scope.runTest {
            val vehicle = askingForItem0Only()
            launch {
                delay(4_000)
                inputs.send(UploadInput.Received(ack(INVALID_SEQUENCE)))
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, partial(0..1)))
            currentTime shouldBeEqualTo 13_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN item 0 sent and a stale ACCEPTED at 4 s WHEN uploaded THEN the wait ends 9 s after the request`() =
        scope.runTest {
            val vehicle = askingForItem0Only()
            launch {
                delay(4_000)
                inputs.send(UploadInput.Received(ack(ACCEPTED)))
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, partial(0..1)))
            currentTime shouldBeEqualTo VEHICLE_DELAY + 9_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN a stop at 2 s and requests after it WHEN uploaded THEN nothing more is sent and no answer at 11 s`() =
        scope.runTest {
            val vehicle = askingForItem0Only()
            launch {
                delay(2_000)
                inputs.send(UploadInput.Stop(NotSentReason.KeyChanged))
                delay(1_000)
                inputs.send(UploadInput.Received(request(seq = 1)))
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(NotSentReason.KeyChanged, partial(0..1)))
            sent.map { it.second } shouldBeEqualTo listOf(plan.countMessage(), items[0], CLEAR)
            currentTime shouldBeEqualTo 11_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN a request past the count WHEN uploaded THEN failed only 9 s later, the vehicle outwaited`() =
        scope.runTest {
            val vehicle =
                answering { message -> if (message is MissionCount) listOf(request(seq = 3)) else emptyList() }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(failed(BadRequest.OutOfRange(3), OnBoardMission.PreviousCut(count = 3)))
            sent.map { it.second } shouldBeEqualTo listOf(plan.countMessage(), CLEAR)
            currentTime shouldBeEqualTo VEHICLE_DELAY + 9_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN item 0 asked for every second without end WHEN uploaded THEN no answer at the 21 s limit plus 9 s`() =
        scope.runTest {
            val vehicle = askingForItem0Only()
            launch {
                repeat(ENDLESS_REQUESTS) {
                    delay(1_000)
                    inputs.send(UploadInput.Received(request(seq = 0)))
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, partial(0..1)))
            currentTime shouldBeEqualTo 30_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN a stop at 20 s WHEN the 21 s limit passes THEN the stop keeps its full 9 s`() = scope.runTest {
        val vehicle = askingForItem0Only()
        launch {
            repeat(ENDLESS_REQUESTS) {
                delay(1_000)
                if (it == STOP_AT_SECOND) inputs.send(UploadInput.Stop(NotSentReason.KeyChanged))
                inputs.send(UploadInput.Received(request(seq = 0)))
            }
        }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
        val result = deferred.await()

        result shouldBeEqualTo cleared(noAnswer(NotSentReason.KeyChanged, partial(0..1)))
        currentTime shouldBeEqualTo 29_000L + VEHICLE_DELAY
    }

    @Test
    fun `GIVEN a vehicle answering 2,5 s late WHEN uploaded THEN accepted within the limit`() = scope.runTest {
        val vehicle = answering(delayMillis = SLOW_VEHICLE_DELAY) { message ->
            when (message) {
                is MissionCount -> listOf(request(seq = 0))
                is MissionItemInt -> listOf(if (message.seq < 2) request(message.seq + 1) else ack(ACCEPTED))
                else -> emptyList()
            }
        }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
        val result = deferred.await()

        result shouldBeEqualTo UploadResult.Accepted
        currentTime shouldBeEqualTo 4 * SLOW_VEHICLE_DELAY
    }

    @Test
    fun `GIVEN the first count refused WHEN uploaded THEN not sent at once`() = scope.runTest {
        val refusing: suspend (MavlinkMessage) -> UploadSend = { UploadSend.Refused(NotSentReason.LinkLost) }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, refusing, inputs) }
        val result = deferred.await()

        result shouldBeEqualTo UploadResult.NotSent(UploadNotSentReason.Refused(NotSentReason.LinkLost))
        currentTime shouldBeEqualTo 0L
    }

    @Test
    fun `GIVEN item 1 refused and the clear unanswered WHEN uploaded THEN no answer with item 1 not stored`() =
        scope.runTest {
            val vehicle: suspend (MavlinkMessage) -> UploadSend = { message ->
                when {
                    message is MissionItemInt && message.seq == 1 -> UploadSend.Refused(NotSentReason.RouteChanged)

                    else -> {
                        sent += testScheduler.currentTime to message
                        val next = if (message is MissionCount) 0 else 1
                        launch {
                            delay(VEHICLE_DELAY)
                            inputs.send(UploadInput.Received(request(next)))
                        }
                        UploadSend.Sent
                    }
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                NotSentReason.RouteChanged,
                partial(1..1),
                MissionClear.NoAnswer(stoppedBy = null),
            )
            currentTime shouldBeEqualTo 2 * VEHICLE_DELAY + 9_000L + 4_500L
        }

    @Test
    fun `GIVEN the inputs closed after the count WHEN uploaded THEN counts and clears go on, no answer at 16,5 s`() =
        scope.runTest {
            val vehicle = answering(clearReply = emptyList()) { emptyList() }
            inputs.close()

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = null,
                OnBoardMission.PreviousCut(count = 3),
                MissionClear.NoAnswer(stoppedBy = null),
            )
            sent.map { it.first } shouldBeEqualTo listOf(0L, 1_500L, 3_000L, 12_000L, 13_500L, 15_000L)
            currentTime shouldBeEqualTo 16_500L
        }

    @Test
    fun `GIVEN a vehicle refusing the clear WHEN its wait passes THEN the refusal and what it may hold`() =
        scope.runTest {
            val vehicle = answering(clearReply = listOf(ack(ERROR))) { emptyList() }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = null,
                OnBoardMission.PreviousCut(count = 3),
                MissionClear.Refused(MissionResult.ERROR),
            )
            currentTime shouldBeEqualTo 12_000L + 1_500L
        }

    @Test
    fun `GIVEN a late ERROR then the clear's ACCEPTED WHEN a failed upload clears THEN the ACCEPTED wins`() =
        scope.runTest {
            val vehicle = answering(clearReply = listOf(ack(ERROR), ack(ACCEPTED))) { emptyList() }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo cleared(noAnswer(stoppedBy = null, OnBoardMission.PreviousCut(count = 3)))
            currentTime shouldBeEqualTo 12_000L + VEHICLE_DELAY
        }

    @Test
    fun `GIVEN DENIED then ERROR to the clear WHEN its wait passes THEN refused as DENIED, sent once`() =
        scope.runTest {
            val vehicle = answering(clearReply = listOf(ack(DENIED), ack(ERROR))) { emptyList() }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = null,
                OnBoardMission.PreviousCut(count = 3),
                MissionClear.Refused(MissionResult.DENIED),
            )
            sent.drop(COUNT_ATTEMPTS) shouldBeEqualTo listOf(12_000L to CLEAR)
            currentTime shouldBeEqualTo 12_000L + 1_500L
        }

    @Test
    fun `GIVEN a vehicle silent to the clear WHEN a failed upload clears THEN 3 clears 1,5 s apart, mission only`() =
        scope.runTest {
            val vehicle = answering(clearReply = emptyList()) { emptyList() }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(plan, vehicle, inputs) }
            val result = deferred.await()

            result shouldBeEqualTo UploadResult.NoAnswer(
                stoppedBy = null,
                OnBoardMission.PreviousCut(count = 3),
                MissionClear.NoAnswer(stoppedBy = null),
            )
            sent.drop(COUNT_ATTEMPTS) shouldBeEqualTo listOf(12_000L to CLEAR, 13_500L to CLEAR, 15_000L to CLEAR)
            currentTime shouldBeEqualTo 16_500L
        }

    /**
     * A vehicle that answers each message it gets, [delayMillis] later, with what [reply] says, and each clear with
     * [clearReply].
     */
    private fun TestScope.answering(
        delayMillis: Long = VEHICLE_DELAY,
        clearReply: List<MavlinkMessage> = listOf(ack(ACCEPTED)),
        reply: (MavlinkMessage) -> List<MavlinkMessage>,
    ): suspend (MavlinkMessage) -> UploadSend = { message ->
        sent += testScheduler.currentTime to message
        val answers = if (message is MissionClearAll) clearReply else reply(message)
        launch {
            delay(delayMillis)
            answers.forEach { inputs.send(UploadInput.Received(it)) }
        }
        UploadSend.Sent
    }

    private fun TestScope.askingForItem0Only() =
        answering { message -> if (message is MissionCount) listOf(request(seq = 0)) else emptyList() }

    private fun partial(routeItems: IntRange) = OnBoardMission.Partial(routeItems, count = 3)

    /** What the vehicle accepting the clear leaves: no mission at all. */
    private fun cleared(failure: UploadResult): UploadResult = when (failure) {
        is UploadResult.NoAnswer -> failure.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared)
        is UploadResult.Failed -> failure.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared)
        is UploadResult.Rejected -> failure.copy(vehicleMayHold = OnBoardMission.Cleared, clear = MissionClear.Cleared)
        UploadResult.Accepted, is UploadResult.NotSent -> error("$failure is never cleared")
    }

    private companion object {
        const val VEHICLE_DELAY = 20L
        const val TELEMETRY_FRAMES = 40
        const val ENDLESS_REQUESTS = 60
        const val STOP_AT_SECOND = 19
        const val SLOW_VEHICLE_DELAY = 2_500L
        const val ACCEPTED = 0
        const val ERROR = 1
        const val DENIED = 14
        const val COUNT_ATTEMPTS = 3

        val CLEAR = MissionClearAll(targetSystem = 1, targetComponent = 1, missionType = 0)
        const val INVALID_SEQUENCE = 13

        fun request(seq: Int) = MissionRequest(255, 190, seq, missionType = 0)

        fun ack(type: Int) = MissionAck(255, 190, type, missionType = 0, opaqueId = 0)

        fun noAnswer(stoppedBy: NotSentReason?, held: OnBoardMission) =
            UploadResult.NoAnswer(stoppedBy, held, MissionClear.NotNeeded)

        fun failed(request: BadRequest, held: OnBoardMission) =
            UploadResult.Failed(request, held, MissionClear.NotNeeded)

        fun home() = item(seq = 0).copy(frame = 0, current = 1)

        fun item(seq: Int) = MissionItemInt(
            targetSystem = 1,
            targetComponent = 1,
            seq = seq,
            frame = 3,
            command = 16,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = -353_633_515,
            y = 1_491_652_412,
            z = 10f,
            missionType = 0,
        )
    }
}
