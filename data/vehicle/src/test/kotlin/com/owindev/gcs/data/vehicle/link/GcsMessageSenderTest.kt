package com.owindev.gcs.data.vehicle.link

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.FrameSigner
import com.owindev.gcs.core.mavlink.MavlinkEncoder
import com.owindev.gcs.core.mavlink.MavlinkMessage.CommandLong
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionClearAll
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestList
import com.owindev.gcs.core.mavlink.MavlinkMessage.ParamRequestRead
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.MavlinkParser
import com.owindev.gcs.core.mavlink.SignatureResult
import com.owindev.gcs.core.mavlink.SignatureVerifier
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.verifyNever
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.core.transport.UdpTransport
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandSendResult
import com.owindev.gcs.data.vehicle.recording.FlightRecorder
import com.owindev.gcs.data.vehicle.recording.ignoringRecorder
import com.owindev.gcs.data.vehicle.signing.ActiveKey
import com.owindev.gcs.data.vehicle.signing.LinkSigning
import com.owindev.gcs.data.vehicle.signing.SigningClock
import com.owindev.gcs.data.vehicle.signing.linkSigning
import com.owindev.gcs.data.vehicle.signing.signingClock
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * One sequence number for every message of this GCS's component, read back from the sent frames with the
 * codec's parser.
 */
@Tag("REQ-021")
class GcsMessageSenderTest {

    @TempDir
    lateinit var temp: File

    private val transport: UdpTransport = mockk()
    private val recorder: FlightRecorder = ignoringRecorder()
    private val sent = mutableListOf<ByteArray>()
    private var results = mutableListOf<SendResult>()

    private lateinit var sender: GcsMessageSender

    @BeforeEach
    fun setUp() {
        coEvery { transport.send(any(), PEER) } coAnswers {
            sent += firstArg<ByteArray>()
            results.removeFirstOrNull() ?: SendResult.Sent
        }
        sender = GcsMessageSender(transport, recorder, liveSession(), linkSigning())
    }

    @Tag("REQ-037")
    @Test
    fun `GIVEN the link plays a replay WHEN sending THEN nothing leaves and nothing is recorded`() = runTest {
        val replaying = replayingSender()

        val result = replaying.send(HEARTBEAT, PEER)

        result shouldBeEqualTo SendResult.NotOpen
        coVerifyNever {
            transport.send(any(), any())
        }
        verifyNever {
            recorder.sent(any())
        }
    }

    @Test
    fun `GIVEN HEARTBEATs and COMMAND_LONGs WHEN sending them in turn THEN they share one sequence number`() = runTest {
        sender.send(HEARTBEAT, PEER)
        sender.send(COMMAND, PEER)
        sender.send(HEARTBEAT, PEER)

        val result = sender.send(COMMAND, PEER)

        result shouldBeEqualTo SendResult.Sent
        sent.map(::headerOf) shouldBeEqualTo listOf(
            Header(sequence = 0, messageId = HEARTBEAT_ID),
            Header(sequence = 1, messageId = COMMAND_LONG_ID),
            Header(sequence = 2, messageId = HEARTBEAT_ID),
            Header(sequence = 3, messageId = COMMAND_LONG_ID),
        )
    }

    @Tag("REQ-028")
    @Test
    fun `GIVEN HEARTBEATs and PARAM_REQUEST_READs WHEN sending them in turn THEN they share one sequence number`() =
        runTest {
            sender.send(HEARTBEAT, PEER)
            sender.send(PARAM_REQUEST, PEER)
            sender.send(HEARTBEAT, PEER)

            val result = sender.send(PARAM_REQUEST, PEER)

            result shouldBeEqualTo SendResult.Sent
            sent.map(::headerOf) shouldBeEqualTo listOf(
                Header(sequence = 0, messageId = HEARTBEAT_ID),
                Header(sequence = 1, messageId = PARAM_REQUEST_READ_ID),
                Header(sequence = 2, messageId = HEARTBEAT_ID),
                Header(sequence = 3, messageId = PARAM_REQUEST_READ_ID),
            )
        }

    @Test
    fun `GIVEN a closed link and then a failure WHEN sending THEN the sequence number only advances once sent`() =
        runTest {
            results = mutableListOf(SendResult.NotOpen, SendResult.Failed(IOException()))
            sender.send(HEARTBEAT, PEER)
            sender.send(COMMAND, PEER)

            val result = sender.send(COMMAND, PEER)

            result shouldBeEqualTo SendResult.Sent
            sent.map { headerOf(it).sequence } shouldBeEqualTo listOf(0, 0, 0)
        }

    @Test
    fun `GIVEN many senders at once WHEN they all send THEN no sequence number is used twice`() = runTest {
        coEvery { transport.send(any(), PEER) } coAnswers {
            // A send that suspends, as a real socket write on the IO dispatcher does, so the others run meanwhile.
            delay(SEND_TIME)
            sent += firstArg<ByteArray>()
            SendResult.Sent
        }
        val senders = List(SENDS_AT_ONCE) { index ->
            async(start = CoroutineStart.UNDISPATCHED) {
                if (index % 2 == 0) sender.send(HEARTBEAT, PEER) else sender.send(COMMAND, PEER)
            }
        }

        val result = senders.awaitAll()

        result.toSet() shouldBeEqualTo setOf(SendResult.Sent)
        sent.map { headerOf(it).sequence }.sorted() shouldBeEqualTo (0 until SENDS_AT_ONCE).toList()
    }

    @Test
    fun `GIVEN 256 messages sent WHEN the next one goes out THEN the sequence number wraps to 0`() = runTest {
        repeat(SEQUENCE_NUMBERS) { sender.send(HEARTBEAT, PEER) }

        val result = sender.send(COMMAND, PEER)

        result shouldBeEqualTo SendResult.Sent
        sent.takeLast(2).map { headerOf(it).sequence } shouldBeEqualTo listOf(LAST_SEQUENCE, 0)
    }

    @Tag("REQ-049")
    @Test
    fun `GIVEN a closed link and then an open one WHEN sending THEN only the frames sent are recorded`() = runTest {
        val recorded = mutableListOf<ByteArray>()
        every { recorder.sent(capture(recorded)) } just runs
        results = mutableListOf(SendResult.NotOpen)
        sender.send(HEARTBEAT, PEER)

        val result = sender.send(COMMAND, PEER)

        result shouldBeEqualTo SendResult.Sent
        recorded.map { it.asList() } shouldBeEqualTo listOf(sent[1].asList())
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN an open route WHEN sending a command THEN it leaves to that address and is recorded`() = runTest {
        val recorded = mutableListOf<ByteArray>()
        every { recorder.sent(capture(recorded)) } just runs

        val result = sender.send(COMMAND) { OPEN_ROUTE }

        result shouldBeEqualTo CommandSendResult.Sent
        sent.map(::headerOf) shouldBeEqualTo listOf(Header(sequence = 0, messageId = COMMAND_LONG_ID))
        recorded.map { it.asList() } shouldBeEqualTo listOf(sent.single().asList())
    }

    @Tag("REQ-043")
    @Test
    fun `GIVEN a closed route WHEN sending a command THEN nothing leaves and the route's reason is returned`() =
        runTest {
            val closed = CommandRoute.Closed(NotSentReason.RouteChanged)

            val result = sender.send(COMMAND) { closed }

            result shouldBeEqualTo CommandSendResult.NotSent(NotSentReason.RouteChanged)
            coVerifyNever {
                transport.send(any(), any())
            }
            verifyNever {
                recorder.sent(any())
            }
        }

    @Tag("REQ-037")
    @Tag("REQ-043")
    @Test
    fun `GIVEN the link plays a replay WHEN sending a command THEN nothing leaves and the route is never read`() =
        runTest {
            var routeReads = 0
            val replaying = replayingSender()

            val result = replaying.send(COMMAND) {
                routeReads++
                OPEN_ROUTE
            }

            result shouldBeEqualTo CommandSendResult.NotSent(NotSentReason.Replay)
            routeReads shouldBeEqualTo 0
            coVerifyNever {
                transport.send(any(), any())
            }
        }

    @Tag("REQ-043")
    @Test
    fun `GIVEN a HEARTBEAT being sent WHEN a command waits for the lock THEN its route is read after the HEARTBEAT`() =
        runTest {
            coEvery { transport.send(any(), PEER) } coAnswers {
                delay(SEND_TIME)
                sent += firstArg<ByteArray>()
                SendResult.Sent
            }
            var framesSentWhenRouteRead = -1
            async(start = CoroutineStart.UNDISPATCHED) { sender.send(HEARTBEAT, PEER) }

            val deferred = async(start = CoroutineStart.UNDISPATCHED) {
                sender.send(COMMAND) {
                    framesSentWhenRouteRead = sent.size
                    OPEN_ROUTE
                }
            }
            val result = deferred.await()

            result shouldBeEqualTo CommandSendResult.Sent
            framesSentWhenRouteRead shouldBeEqualTo 1
        }

    @Tag("REQ-043")
    @Test
    fun `GIVEN a closed socket and then a failure WHEN sending commands THEN neither is sent and each says why`() =
        runTest {
            results = mutableListOf(SendResult.NotOpen, SendResult.Failed(IOException()))

            val result = List(2) { sender.send(COMMAND) { OPEN_ROUTE } }

            result shouldBeEqualTo listOf(
                CommandSendResult.NotSent(NotSentReason.LinkLost),
                CommandSendResult.NotSent(NotSentReason.SendFailed),
            )
        }

    @Tag("REQ-042")
    @Test
    fun `GIVEN a sender already cancelled WHEN it sends a command THEN nothing leaves`() = runTest {
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            coroutineContext.job.cancel()
            sender.send(COMMAND) { OPEN_ROUTE }
        }

        cancelled.join()

        sent shouldBeEqualTo emptyList()
    }

    @Tag("REQ-049")
    @Test
    fun `GIVEN a sender cancelled during the socket write WHEN the frame leaves THEN it is recorded and numbered`() =
        runTest {
            val recorded = mutableListOf<ByteArray>()
            every { recorder.sent(capture(recorded)) } just runs
            lateinit var cancelled: Job
            coEvery { transport.send(any(), PEER) } coAnswers {
                cancelled.cancel()
                sent += firstArg<ByteArray>()
                // The frame left; the return then throws, as from `UdpTransport.send`'s withContext.
                yield()
                SendResult.Sent
            }
            cancelled = launch(start = CoroutineStart.LAZY) { sender.send(COMMAND) { OPEN_ROUTE } }

            cancelled.join()
            val result = sender.send(HEARTBEAT, PEER)

            result shouldBeEqualTo SendResult.Sent
            recorded.size shouldBeEqualTo 2
            sent.map { headerOf(it).sequence } shouldBeEqualTo listOf(0, 1)
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN an open route WHEN a count, an item and a clear are sent THEN they leave in turn and are recorded`() =
        runTest {
            val recorded = mutableListOf<ByteArray>()
            every { recorder.sent(capture(recorded)) } just runs
            sender.send(COMMAND) { OPEN_ROUTE }

            val result = listOf(
                sender.sendMission(MISSION_COUNT) { OPEN_ROUTE },
                sender.sendMission(MISSION_ITEM) { OPEN_ROUTE },
                sender.sendMission(MISSION_CLEAR) { OPEN_ROUTE },
            )

            result shouldBeEqualTo List(3) { CommandSendResult.Sent }
            sent.map(::headerOf) shouldBeEqualTo listOf(
                Header(sequence = 0, messageId = COMMAND_LONG_ID),
                Header(sequence = 1, messageId = MISSION_COUNT_ID),
                Header(sequence = 2, messageId = MISSION_ITEM_INT_ID),
                Header(sequence = 3, messageId = MISSION_CLEAR_ALL_ID),
            )
            recorded.map { it.asList() } shouldBeEqualTo sent.map { it.asList() }
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN an open route WHEN a read's three messages are sent THEN they leave in turn and are recorded`() =
        runTest {
            val recorded = mutableListOf<ByteArray>()
            every { recorder.sent(capture(recorded)) } just runs

            val result = listOf(
                sender.sendMission(MISSION_REQUEST_LIST) { OPEN_ROUTE },
                sender.sendMission(MISSION_REQUEST_INT) { OPEN_ROUTE },
                sender.sendMission(MISSION_ACK) { OPEN_ROUTE },
            )

            result shouldBeEqualTo List(3) { CommandSendResult.Sent }
            sent.map(::headerOf) shouldBeEqualTo listOf(
                Header(sequence = 0, messageId = MISSION_REQUEST_LIST_ID),
                Header(sequence = 1, messageId = MISSION_REQUEST_INT_ID),
                Header(sequence = 2, messageId = MISSION_ACK_ID),
            )
            recorded.map { it.asList() } shouldBeEqualTo sent.map { it.asList() }
        }

    @Tag("REQ-058")
    @Test
    fun `GIVEN a closed route WHEN a read's three messages are sent THEN nothing leaves and each says why`() = runTest {
        val closed = CommandRoute.Closed(NotSentReason.Busy)

        val result = listOf(
            sender.sendMission(MISSION_REQUEST_LIST) { closed },
            sender.sendMission(MISSION_REQUEST_INT) { closed },
            sender.sendMission(MISSION_ACK) { closed },
        )

        result shouldBeEqualTo List(3) { CommandSendResult.NotSent(NotSentReason.Busy) }
        coVerifyNever {
            transport.send(any(), any())
        }
    }

    @Tag("REQ-057")
    @Test
    fun `GIVEN a closed route WHEN a count, an item and a clear are sent THEN nothing leaves and each says why`() =
        runTest {
            val closed = CommandRoute.Closed(NotSentReason.NotLanded)

            val result = listOf(
                sender.sendMission(MISSION_COUNT) { closed },
                sender.sendMission(MISSION_ITEM) { closed },
                sender.sendMission(MISSION_CLEAR) { closed },
            )

            result shouldBeEqualTo List(3) { CommandSendResult.NotSent(NotSentReason.NotLanded) }
            coVerifyNever {
                transport.send(any(), any())
            }
        }

    @Tag("REQ-037")
    @Tag("REQ-057")
    @Test
    fun `GIVEN the link plays a replay WHEN an item is sent THEN nothing leaves and the route is never read`() =
        runTest {
            var routeReads = 0
            val replaying = replayingSender()

            val result = replaying.sendMission(MISSION_ITEM) {
                routeReads++
                OPEN_ROUTE
            }

            result shouldBeEqualTo CommandSendResult.NotSent(NotSentReason.Replay)
            routeReads shouldBeEqualTo 0
            coVerifyNever {
                transport.send(any(), any())
            }
        }

    @Tag("REQ-057")
    @Test
    fun `GIVEN a closed socket and then a failure WHEN items are sent THEN neither is sent and each says why`() =
        runTest {
            results = mutableListOf(SendResult.NotOpen, SendResult.Failed(IOException()))

            val result = List(2) { sender.sendMission(MISSION_ITEM) { OPEN_ROUTE } }

            result shouldBeEqualTo listOf(
                CommandSendResult.NotSent(NotSentReason.LinkLost),
                CommandSendResult.NotSent(NotSentReason.SendFailed),
            )
        }

    @Tag("REQ-064")
    @Test
    fun `GIVEN an active key WHEN every message of the app is sent THEN each leaves signed and is logged unsigned`() =
        runTest {
            val recorded = mutableListOf<ByteArray>()
            every { recorder.sent(capture(recorded)) } just runs
            val signed = signedSender()
            val verifier = SignatureVerifier(KEY)
            sendEverything(sender)
            val unsigned = sent.toList()
            listOf(sent, recorded).forEach { it.clear() }

            sendEverything(signed)
            val result = sent.map { verifier.verify(MavlinkParser(MavlinkMessages).parseRaw(it).single(), TIME) }

            result shouldBeEqualTo List(10) { SignatureResult.VERIFIED }
            sent.map(::headerOf) shouldBeEqualTo unsigned.map(::headerOf)
            recorded.map { it.asList() } shouldBeEqualTo unsigned.map { it.asList() }
        }

    @Tag("REQ-066")
    @Test
    fun `GIVEN a read that must be signed WHEN there is no key or a replay plays THEN only the signed one leaves`() =
        runTest {
            val withoutKey = sender.send(PARAM_REQUEST, PEER, signedOnly = true)
            val inReplay = replayingSender(
                linkSigning(ActiveKey.Held(KEY), signedClock()),
            ).send(PARAM_REQUEST, PEER, signedOnly = true)
            val before = sent.size

            val result = signedSender().send(PARAM_REQUEST, PEER, signedOnly = true)

            withoutKey shouldBeInstanceOf SendResult.Failed::class
            inReplay shouldBeEqualTo SendResult.NotOpen
            before shouldBeEqualTo 0
            result shouldBeEqualTo SendResult.Sent
            SignatureVerifier(KEY).verify(MavlinkParser(MavlinkMessages).parseRaw(sent.single()).single(), TIME)
                .shouldBeEqualTo(SignatureResult.VERIFIED)
        }

    @Tag("REQ-064")
    @Test
    fun `GIVEN a signed frame that did not leave WHEN sending again THEN its time is not used again`() = runTest {
        val signed = signedSender()
        results = mutableListOf(SendResult.Failed(IOException()))
        signed.send(HEARTBEAT, PEER)

        val result = signed.send(HEARTBEAT, PEER)

        result shouldBeEqualTo SendResult.Sent
        sent.map { it.asList() } shouldBeEqualTo listOf(TIME, TIME + 1).map { time ->
            val frame = MavlinkEncoder.encode(sequence = 0, systemId = 255, componentId = 190, HEARTBEAT)
            FrameSigner(KEY, linkId = 100).sign(frame, time).asList()
        }
    }

    @Tag("REQ-064")
    @Test
    fun `GIVEN a key that cannot be read or is not read yet WHEN sending THEN nothing leaves and the reason is told`() =
        runTest {
            val withheld = listOf(ActiveKey.Lost, ActiveKey.Loading).map { key ->
                GcsMessageSender(transport, recorder, liveSession(), linkSigning(key))
            }

            val result = withheld.flatMap { sender ->
                listOf(sender.send(COMMAND) { OPEN_ROUTE }, sender.sendMission(MISSION_COUNT) { OPEN_ROUTE })
            }
            val requests = withheld.map { it.send(HEARTBEAT, PEER) }

            result shouldBeEqualTo List(4) { CommandSendResult.NotSent(NotSentReason.SigningKeyUnavailable) }
            requests.forEach { it shouldBeInstanceOf SendResult.Failed::class }
            coVerifyNever {
                transport.send(any(), any())
            }
            verifyNever {
                recorder.sent(any())
            }
        }

    @Tag("REQ-043")
    @Tag("REQ-064")
    @Test
    fun `GIVEN a slow disk before a frame WHEN its route closes or a replay starts THEN it does not leave`() = runTest {
        var route: CommandRoute = OPEN_ROUTE
        val session = MutableStateFlow(FIRST_SESSION)
        val clock: SigningClock = mockk()
        coEvery { clock.prepare() } coAnswers { delay(SEND_TIME) }
        val signing = linkSigning(ActiveKey.Held(KEY), clock)
        val signed = GcsMessageSender(transport, recorder, sessionOn(session), signing)
        val command = async(start = CoroutineStart.UNDISPATCHED) { signed.send(COMMAND) { route } }
        route = CommandRoute.Closed(NotSentReason.LinkLost)
        val commandResult = command.await()
        val heartbeat = async(start = CoroutineStart.UNDISPATCHED) { signed.send(HEARTBEAT, PEER) }
        session.value = REPLAY_SESSION

        val result = heartbeat.await()

        commandResult shouldBeEqualTo CommandSendResult.NotSent(NotSentReason.LinkLost)
        result shouldBeEqualTo SendResult.NotOpen
        coVerifyNever {
            transport.send(any(), any())
        }
    }

    private suspend fun sendEverything(sender: GcsMessageSender) {
        sender.send(HEARTBEAT, PEER)
        sender.send(COMMAND, PEER)
        sender.send(PARAM_REQUEST, PEER)
        sender.send(COMMAND) { OPEN_ROUTE }
        listOf(MISSION_COUNT, MISSION_ITEM, MISSION_CLEAR, MISSION_REQUEST_LIST, MISSION_REQUEST_INT, MISSION_ACK)
            .forEach { message -> sender.sendMission(message) { OPEN_ROUTE } }
    }

    private fun replayingSender(signing: LinkSigning = linkSigning()) =
        GcsMessageSender(transport, recorder, sessionOn(MutableStateFlow(REPLAY_SESSION)), signing)

    private fun signedSender() =
        GcsMessageSender(transport, recorder, liveSession(), linkSigning(ActiveKey.Held(KEY), signedClock()))

    private fun signedClock(): SigningClock = signingClock(temp, Instant.parse("2026-12-16T12:00:00Z"))

    /** The header fields this test checks, as the codec's parser reads them. */
    private data class Header(val sequence: Int, val messageId: Int)

    private fun headerOf(datagram: ByteArray): Header {
        val frame = MavlinkParser(MavlinkMessages).parse(datagram).single()
        return Header(frame.sequence, frame.messageId)
    }

    private companion object {
        // 2026-12-16T12:00:00Z in units of 10 us since 2015-01-01.
        const val TIME = 37_735_200_000_000L
        val KEY = ByteArray(32) { it.toByte() }

        const val HEARTBEAT_ID = 0
        const val COMMAND_LONG_ID = 76
        const val PARAM_REQUEST_READ_ID = 20
        const val MISSION_COUNT_ID = 44
        const val MISSION_CLEAR_ALL_ID = 45
        const val MISSION_ITEM_INT_ID = 73
        const val MISSION_REQUEST_LIST_ID = 43
        const val MISSION_REQUEST_INT_ID = 51
        const val MISSION_ACK_ID = 47
        const val SENDS_AT_ONCE = 10
        const val SEND_TIME = 10L
        const val SEQUENCE_NUMBERS = 256
        const val LAST_SEQUENCE = 255

        val PEER = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
        val OPEN_ROUTE = CommandRoute.Open(PEER)
        val HEARTBEAT = GcsHeartbeatSender.GCS_HEARTBEAT
        val PARAM_REQUEST = ParamRequestRead(targetSystem = 1, targetComponent = 1, paramId = "BATT_MONITOR")
        val MISSION_COUNT =
            MissionCount(targetSystem = 1, targetComponent = 1, count = 3, missionType = 0, opaqueId = 0)
        val MISSION_CLEAR = MissionClearAll(targetSystem = 1, targetComponent = 1, missionType = 0)
        val MISSION_REQUEST_LIST = MissionRequestList(targetSystem = 1, targetComponent = 1, missionType = 0)
        val MISSION_REQUEST_INT = MissionRequestInt(targetSystem = 1, targetComponent = 1, seq = 1, missionType = 0)
        val MISSION_ACK = MissionAck(targetSystem = 1, targetComponent = 1, type = 0, missionType = 0, opaqueId = 0)
        val MISSION_ITEM = MissionItemInt(
            targetSystem = 1,
            targetComponent = 1,
            seq = 1,
            frame = 3,
            command = 22,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = Float.NaN,
            x = -353_633_515,
            y = 1_491_652_412,
            z = 10f,
            missionType = 0,
        )
        val COMMAND = CommandLong(
            targetSystem = 1,
            targetComponent = 1,
            command = 511,
            confirmation = 0,
            param1 = 30f,
            param2 = 100_000f,
            param3 = 0f,
            param4 = 0f,
            param5 = 0f,
            param6 = 0f,
            param7 = 0f,
        )
    }
}
