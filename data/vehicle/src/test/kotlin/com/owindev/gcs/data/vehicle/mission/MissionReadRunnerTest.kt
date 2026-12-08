package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.RouteItem.ReturnToLaunch
import com.owindev.gcs.core.domain.route.RouteItem.TakeOff
import com.owindev.gcs.core.domain.route.RouteItem.Waypoint
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.domain.route.readback.VehicleMission
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkDecoder
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemReached
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestList
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.MavlinkParser
import com.owindev.gcs.core.mavlink.TlogReader
import com.owindev.gcs.core.testing.readFixture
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

/** The download's waits of ADR 0010 in virtual time, with every answer kept off a timeout's edge (#36). */
// Real time, in a thread of its own: a broken condition can leave the runner looping without ever suspending (#165).
@Timeout(value = 5, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-058")
class MissionReadRunnerTest {

    private val messages = Channel<MavlinkMessage>(Channel.UNLIMITED)
    private val sent = mutableListOf<Pair<Long, MavlinkMessage>>()
    private val scope = TestScope()

    private lateinit var runner: MissionReadRunner

    @BeforeEach
    fun setUp() {
        runner = MissionReadRunner(scope.testScheduler.timeSource)
    }

    @Test
    fun `GIVEN the mission QGroundControl downloaded WHEN read THEN asks as it did, home excluded, for its items`() =
        scope.runTest {
            val download = capturedDownload()
            val answers = download.filter { (from, _) -> from == VEHICLE_SYSTEM_ID }.map { (_, message) -> message }
            val asked = download.filter { (from, _) -> from == GCS_SYSTEM_ID }.map { (_, message) -> message }
            val vehicle = answering { message ->
                when (message) {
                    is MissionRequestList -> answers.filterIsInstance<MissionCount>()
                    is MissionRequestInt -> answers.filterIsInstance<MissionItemInt>().filter { it.seq == message.seq }
                    else -> emptyList()
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
            val result = deferred.await()

            result shouldBeEqualTo DownloadResult.Complete(VehicleMission.Items(DOWNLOADED.map(VehicleItem::Known)))
            sent.map { it.second } shouldBeEqualTo
                listOf(LIST) + asked.filterNot { it is MissionRequestInt && it.seq == 0 }
        }

    @Test
    fun `GIVEN a silent vehicle WHEN read THEN asks at 0, 1,5 and 3 s and fails at 4,5 s`() = scope.runTest {
        val vehicle = answering { emptyList() }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo NO_ANSWER
        sent shouldBeEqualTo listOf(0L to LIST, 1_500L to LIST, 3_000L to LIST)
        currentTime shouldBeEqualTo 4_500L
    }

    @Test
    fun `GIVEN telemetry every 0,4 s and no answer WHEN read THEN telemetry restarts no wait`() = scope.runTest {
        val vehicle = answering { emptyList() }
        launch {
            repeat(TELEMETRY_FRAMES) {
                messages.send(MissionItemReached(seq = 1))
                delay(400)
            }
        }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo NO_ANSWER
        currentTime shouldBeEqualTo 4_500L
    }

    @Test
    fun `GIVEN the count repeated every 0,4 s and no item WHEN read THEN fails 4,5 s after asking for it`() =
        scope.runTest {
            val vehicle =
                answering { message -> if (message is MissionRequestList) listOf(count(3)) else emptyList() }
            launch {
                repeat(TELEMETRY_FRAMES) {
                    delay(400)
                    messages.send(count(3))
                }
            }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
            val result = deferred.await()

            result shouldBeEqualTo NO_ANSWER
            currentTime shouldBeEqualTo VEHICLE_DELAY + 4_500L
        }

    @Test
    fun `GIVEN ten items, each 3 s late at its third request WHEN read THEN the mission is complete`() = scope.runTest {
        val vehicle = answeringThirdRequests(items = 10, delayMillis = VEHICLE_DELAY)

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo DownloadResult.Complete(VehicleMission.Items(List(10) { RTL }))
        currentTime shouldBeEqualTo VEHICLE_DELAY + 10 * (3_000L + VEHICLE_DELAY)
    }

    @Test
    fun `GIVEN ten items, each 4,4 s late at its third request WHEN read THEN fails at the 34,5 s limit`() =
        scope.runTest {
            val vehicle = answeringThirdRequests(items = 10, delayMillis = 1_400L)

            val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
            val result = deferred.await()

            result shouldBeEqualTo NO_ANSWER
            currentTime shouldBeEqualTo 34_500L
        }

    @Test
    fun `GIVEN a request the sender refuses WHEN read THEN fails as not sent at once`() = scope.runTest {
        val vehicle: suspend (MavlinkMessage) -> UploadSend = { UploadSend.Refused(NotSentReason.KeyChanged) }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo DownloadResult.Failed(ReadFailure.NotSent(NotSentReason.KeyChanged))
        currentTime shouldBeEqualTo 0L
    }

    @Test
    fun `GIVEN only the final MISSION_ACK refused WHEN read THEN the mission is complete`() = scope.runTest {
        val vehicle: suspend (MavlinkMessage) -> UploadSend = { message ->
            messages.send(count(0))
            if (message is MissionAck) UploadSend.Refused(NotSentReason.KeyChanged) else UploadSend.Sent
        }

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo DownloadResult.Complete(VehicleMission.Items(emptyList()))
    }

    @Test
    fun `GIVEN no more messages to come WHEN read THEN every wait still runs`() = scope.runTest {
        val vehicle = answering { emptyList() }
        messages.close()

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { runner.run(VEHICLE, vehicle, messages) }
        val result = deferred.await()

        result shouldBeEqualTo NO_ANSWER
        sent.map { it.first } shouldBeEqualTo listOf(0L, 1_500L, 3_000L)
        currentTime shouldBeEqualTo 4_500L
    }

    /** A vehicle that answers each message it gets with what [reply] says, [delayMillis] of that message later. */
    private fun TestScope.answering(
        delayMillis: (MavlinkMessage) -> Long = { VEHICLE_DELAY },
        reply: (MavlinkMessage) -> List<MavlinkMessage>,
    ): suspend (MavlinkMessage) -> UploadSend = { message ->
        sent += testScheduler.currentTime to message
        val answers = reply(message)
        launch {
            delay(delayMillis(message))
            answers.forEach { messages.send(it) }
        }
        UploadSend.Sent
    }

    private fun TestScope.answeringThirdRequests(items: Int, delayMillis: Long) = answering(
        delayMillis = { message -> if (message is MissionRequestInt) delayMillis else VEHICLE_DELAY },
    ) { message ->
        when {
            message is MissionRequestList -> listOf(count(items + 1))
            message is MissionRequestInt && sent.count { it.second == message } == 3 -> listOf(rtl(message.seq))
            else -> emptyList()
        }
    }

    private companion object {
        const val VEHICLE_DELAY = 20L
        const val TELEMETRY_FRAMES = 20
        const val GCS_SYSTEM_ID = 255
        const val VEHICLE_SYSTEM_ID = 1

        val VEHICLE = SystemId(VEHICLE_SYSTEM_ID)
        val LIST = MissionRequestList(targetSystem = 1, targetComponent = 1, missionType = 0)
        val NO_ANSWER = DownloadResult.Failed(ReadFailure.NoAnswer)
        val RTL = VehicleItem.Known(ReturnToLaunch)

        // The downloaded items 1 to 4 as pymavlink decodes them (`core/mavlink`'s `mission/session.tsv`).
        val DOWNLOADED = listOf(
            TakeOff(altitudeMetres = 10.0),
            Waypoint(latitude = -35.3623715, longitude = 149.1639215, altitudeMetres = 10.0, holdSeconds = 5.0),
            Waypoint(latitude = -35.3625115, longitude = 149.1624946, altitudeMetres = 10.0, holdSeconds = 5.0),
            Waypoint(latitude = -35.3631765, longitude = 149.1626662, altitudeMetres = 10.0, holdSeconds = 0.0),
        )

        /** The mission's download in QGroundControl's session, after its upload: each message and its sender. */
        fun capturedDownload(): List<Pair<Int, MavlinkMessage>> {
            val parser = MavlinkParser(MavlinkMessages)
            val reader = TlogReader()
            val session = (reader.read(readFixture("mission/session.tlog")) + reader.finish())
                .flatMap { parser.parse(it.frame) }
                .map { it.systemId to MavlinkDecoder.decode(it) }
            val count = session.indexOfFirst { (from, message) ->
                from == VEHICLE_SYSTEM_ID && message is MissionCount && message.missionType == 0
            }
            val end = session.withIndex().first { (index, sent) ->
                index > count && sent.first == GCS_SYSTEM_ID && sent.second is MissionAck
            }
            return session.subList(count, end.index + 1)
        }

        fun count(count: Int) = MissionCount(255, 190, count, missionType = 0, opaqueId = 0)

        fun rtl(seq: Int) = MissionItemInt(
            targetSystem = 255,
            targetComponent = 190,
            seq = seq,
            frame = 0,
            command = 20,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = 0,
            y = 0,
            z = 0f,
            missionType = 0,
        )
    }
}
