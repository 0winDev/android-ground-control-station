package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.FrameSigner
import com.owindev.gcs.core.mavlink.MavlinkEncoder
import com.owindev.gcs.core.mavlink.MavlinkMessage.Heartbeat
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.MavlinkParser
import com.owindev.gcs.core.mavlink.RawFrame
import com.owindev.gcs.core.mavlink.TlogReader
import com.owindev.gcs.core.testing.readFixture
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-066")
class LinkGateTest {

    @TempDir
    lateinit var temp: File

    private val testScope = TestScope()
    private val keys = MutableStateFlow(LinkKeys(ActiveKey.Held(KEY)))
    private val activeVehicle = ActiveVehicle()
    private val tally = FrameTally(DeviceClock(testScope.testScheduler.timeSource))
    private val times = FrameTimes(DeviceClock(testScope.testScheduler.timeSource), LinkSecurityRule())
    private val activated = mutableListOf<List<Byte>>()
    private val stored = mutableListOf<KeyChangeResult>()
    private lateinit var clock: SigningClock

    private lateinit var gate: LinkGate

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        gate = gateAt(NOW)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a captured signed session WHEN it comes twice THEN what verified is a replay the second time`() {
        val session = TlogReader().let { it.read(readFixture("signing/session.tlog")) + it.finish() }
        val atSession = gateAt(SESSION_TIME)

        val result =
            List(2) {
                session.groupingBy { atSession.received(raw(it.frame), PEER, FIRST_SESSION) }.eachCount()
            }

        result shouldBeEqualTo listOf(
            mapOf(FrameVerdict.VERIFIED to 389, FrameVerdict.UNSIGNED to 20),
            mapOf(FrameVerdict.REPLAYED to 389, FrameVerdict.UNSIGNED to 20),
        )
    }

    @Test
    fun `GIVEN an active key WHEN a frame does not verify THEN it is rejected with its reason`() {
        val frames = listOf(
            raw(FRAME),
            signed(NEW_KEY, TIME),
            damaged(signed(KEY, TIME)),
            signed(KEY, TIME),
            signed(KEY, TIME),
            signed(KEY, TIME - MINUTE - 1, linkId = 2),
        )

        val result = frames.map { gate.received(it, PEER, FIRST_SESSION) }

        result shouldBeEqualTo listOf(
            FrameVerdict.UNSIGNED,
            FrameVerdict.BAD_SIGNATURE,
            FrameVerdict.BAD_SIGNATURE,
            FrameVerdict.VERIFIED,
            FrameVerdict.REPLAYED,
            FrameVerdict.TOO_OLD,
        )
    }

    @Test
    fun `GIVEN 16 streams heard WHEN another one signs THEN it is rejected as one too many`() {
        val frames = (1..17).map { link -> signed(KEY, TIME, linkId = link) }

        val result = frames.map { gate.received(it, PEER, FIRST_SESSION) }

        result shouldBeEqualTo List(16) { FrameVerdict.VERIFIED } + FrameVerdict.TOO_MANY_STREAMS
    }

    @Test
    fun `GIVEN this GCS's own frame sent back WHEN it comes THEN it is rejected, but none with another ID`() {
        val frames = listOf(
            fromGroundStation(KEY, linkId = 100),
            fromGroundStation(KEY, linkId = 0),
            signed(KEY, TIME, linkId = 100),
            heartbeatFrom(systemId = 255, componentId = 1, KEY, linkId = 100),
            heartbeatFrom(systemId = 1, componentId = 190, KEY, linkId = 100),
        )

        val result = frames.map { gate.received(it, PEER, FIRST_SESSION) }

        result shouldBeEqualTo listOf(FrameVerdict.OWN) + List(4) { FrameVerdict.VERIFIED }
    }

    @Test
    fun `GIVEN each state of the keys WHEN frames come THEN each is taken or rejected as ADR 0012 says`() {
        val notRead = List(3) { FrameVerdict.KEY_UNAVAILABLE }
        val noKey = listOf(FrameVerdict.NO_KEY_NEEDED, FrameVerdict.NOT_VERIFIED, FrameVerdict.NOT_VERIFIED)
        val held = listOf(FrameVerdict.UNSIGNED, FrameVerdict.VERIFIED, FrameVerdict.BAD_SIGNATURE)
        val onlyNew = listOf(FrameVerdict.UNSIGNED, FrameVerdict.BAD_SIGNATURE, FrameVerdict.VERIFIED)
        val expected = listOf(
            LinkKeys(ActiveKey.Loading) to notRead,
            LinkKeys(ActiveKey.None) to noKey,
            LinkKeys(ActiveKey.None, waiting = NEW_KEY) to noKey,
            LinkKeys(ActiveKey.Held(KEY)) to held,
            LinkKeys(ActiveKey.Held(KEY), waiting = NEW_KEY) to held,
            LinkKeys(ActiveKey.Lost) to notRead,
            LinkKeys(ActiveKey.Lost, waiting = NEW_KEY) to onlyNew,
        )

        val result = expected.map { (state, _) ->
            keys.value = state
            val fresh = gateAt(NOW)
            listOf(raw(FRAME), signed(KEY, TIME), signed(NEW_KEY, TIME)).map { fresh.received(it, PEER, FIRST_SESSION) }
        }

        result shouldBeEqualTo expected.map { (_, verdicts) -> verdicts }
    }

    @Test
    fun `GIVEN verdicts WHEN counted THEN each is by system, and unknown messages by none`() {
        val unknown = raw(readFixture("unknown/scaled-pressure.bin"))
        val other = raw(readFixture("derived/heartbeat-sysid-2.bin"))
        listOf(raw(FRAME), raw(FRAME), other, unknown, signed(KEY, TIME)).forEach {
            gate.received(it, PEER, FIRST_SESSION)
        }

        val result = listOf(1, 2, FrameTally.UNKNOWN_SYSTEM).map { tally.of(FrameVerdict.UNSIGNED, it) }

        result shouldBeEqualTo listOf(2L, 1L, 1L)
        tally.of(FrameVerdict.VERIFIED, systemId = 1) shouldBeEqualTo 1L
    }

    @Tag("REQ-068")
    @Test
    fun `GIVEN an active key WHEN a gimbal or a ground station signs THEN only the autopilot's frame counts`() {
        val frames = listOf(
            heartbeatFrom(systemId = 1, componentId = 154, KEY),
            heartbeatFrom(systemId = 255, componentId = 1, KEY),
            fromGroundStation(KEY, linkId = 1),
            signed(KEY, TIME),
        )

        val result = frames.map { frame ->
            gate.received(frame, PEER, FIRST_SESSION)
            times.of(systemId = null).verified
        }

        result shouldBeEqualTo listOf(null, null, null, 0.seconds)
    }

    @Tag("REQ-068")
    @Test
    fun `GIVEN an active key WHEN a rejected frame comes THEN its reason counts for the system it says`() {
        gate.received(raw(FRAME), PEER, FIRST_SESSION)
        gate.received(heartbeatFrom(systemId = 1, componentId = 154, NEW_KEY), PEER, FIRST_SESSION)

        val result = listOf(SystemId(1), SystemId(2), null).map { times.of(it).rejected.keys }

        result shouldBeEqualTo listOf(
            setOf(FrameRejection.BAD_SIGNATURE, FrameRejection.UNSIGNED),
            emptySet(),
            setOf(FrameRejection.UNSIGNED),
        )
    }

    @Tag("REQ-068")
    @Test
    fun `GIVEN a verified vehicle WHEN another key becomes active THEN what verified before no longer counts`() {
        gate.received(signed(KEY, TIME), PEER, FIRST_SESSION)
        val before = times.of(SystemId(1)).verified
        keys.value = LinkKeys(ActiveKey.Held(NEW_KEY))
        gate.received(raw(FRAME), PEER, FIRST_SESSION)

        val result = times.of(SystemId(1)).verified

        listOf(before, result) shouldBeEqualTo listOf(0.seconds, null)
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a waiting key WHEN the active vehicle signs with it THEN it is activated once, even if too old`() =
        testScope.runTest {
            activeVehicle.pinFirst(SystemId(1), FIRST_SESSION)
            keys.value = LinkKeys(ActiveKey.Held(KEY), waiting = NEW_KEY)
            val tooOld = gate.received(signed(NEW_KEY, TIME - MINUTE - 1), PEER, FIRST_SESSION)
            runCurrent()
            val afterTooOld = activated.toList()

            val result = gate.received(signed(NEW_KEY, TIME), PEER, FIRST_SESSION)
            runCurrent()

            listOf(tooOld, result) shouldBeEqualTo List(2) { FrameVerdict.BAD_SIGNATURE }
            afterTooOld shouldBeEqualTo listOf(NEW_KEY.asList())
            activated shouldBeEqualTo listOf(NEW_KEY.asList())
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a waiting key WHEN anyone but the active vehicle signs with it THEN it keeps waiting`() =
        testScope.runTest {
            activeVehicle.pinFirst(SystemId(2), FIRST_SESSION)
            keys.value = LinkKeys(ActiveKey.None, waiting = NEW_KEY)
            val frames = listOf(raw(FRAME), signed(KEY, TIME), signed(NEW_KEY, TIME), fromGroundStation(NEW_KEY, 1))

            frames.forEach { gate.received(it, PEER, FIRST_SESSION) }
            runCurrent()

            activated shouldBeEqualTo emptyList()
            activeVehicle.systemId.value shouldBeEqualTo SystemId(2)
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN the active vehicle WHEN it sends unsigned or with another key THEN the new key keeps waiting`() =
        testScope.runTest {
            activeVehicle.pinFirst(SystemId(1), FIRST_SESSION)
            keys.value = LinkKeys(ActiveKey.None, waiting = NEW_KEY)

            listOf(raw(FRAME), signed(KEY, TIME)).forEach { gate.received(it, PEER, FIRST_SESSION) }
            runCurrent()

            activated shouldBeEqualTo emptyList()
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN no active vehicle WHEN a gimbal or system 255 signs THEN none is pinned`() = testScope.runTest {
        keys.value = LinkKeys(ActiveKey.None, waiting = NEW_KEY)
        val senders = listOf(1 to 154, 255 to 1)

        senders.forEach { (system, component) ->
            gate.received(heartbeatFrom(system, component, NEW_KEY), PEER, FIRST_SESSION)
        }
        runCurrent()

        activeVehicle.systemId.value shouldBeEqualTo null
        activated shouldBeEqualTo emptyList()
    }

    @Tag("REQ-067")
    @Test
    fun `GIVEN two other systems signing in turn with the new key WHEN it waits THEN each is logged once`() {
        val lines = mutableListOf<String>()
        every { Log.w(any(), any<String>()) } answers {
            lines += secondArg<String>()
            0
        }
        activeVehicle.pinFirst(SystemId(1), FIRST_SESSION)
        keys.value = LinkKeys(ActiveKey.Held(KEY), waiting = NEW_KEY)

        repeat(10) {
            listOf(2, 3).forEach { system ->
                gate.received(heartbeatFrom(system, componentId = 1, NEW_KEY), PEER, FIRST_SESSION)
            }
        }

        lines.filter { "signs with the new key" in it }.size shouldBeEqualTo 2
    }

    @Tag("REQ-020")
    @Tag("REQ-067")
    @Test
    fun `GIVEN no active vehicle WHEN a ground station and an autopilot sign with it THEN the autopilot is pinned`() =
        testScope.runTest {
            keys.value = LinkKeys(ActiveKey.Held(KEY), waiting = NEW_KEY)
            gate.received(fromGroundStation(NEW_KEY, 1), PEER, FIRST_SESSION)
            val before = activeVehicle.systemId.value
            gate.received(signed(NEW_KEY, TIME), PEER, FIRST_SESSION)
            runCurrent()

            val result = activeVehicle.systemId.value

            before shouldBeEqualTo null
            result shouldBeEqualTo SystemId(1)
            activated shouldBeEqualTo listOf(NEW_KEY.asList())
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a disk that refuses the new active key WHEN time passes THEN it is stored on a later try`() =
        testScope.runTest {
            stored += listOf(KeyChangeResult.STORAGE_FAILED, KeyChangeResult.DONE)
            keys.value = LinkKeys(ActiveKey.None, waiting = NEW_KEY)
            gate.received(signed(NEW_KEY, TIME), PEER, FIRST_SESSION)
            runCurrent()
            val atOnce = activated.size
            advanceTimeBy(LinkGate.STORE_RETRY * 4)

            val result = activated.size

            atOnce shouldBeEqualTo 1
            result shouldBeEqualTo 2
        }

    @Tag("REQ-063")
    @Tag("REQ-067")
    @Test
    fun `GIVEN a frame heard while its key waited WHEN it comes again once active THEN it is a replay`() {
        keys.value = LinkKeys(ActiveKey.None, waiting = NEW_KEY)
        gate.received(signed(NEW_KEY, TIME), PEER, FIRST_SESSION)
        keys.value = LinkKeys(ActiveKey.Held(NEW_KEY.copyOf()))

        val result = gate.received(signed(NEW_KEY, TIME), PEER, FIRST_SESSION)

        result shouldBeEqualTo FrameVerdict.REPLAYED
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a frame heard WHEN a new key waits and it comes again THEN it is still a replay`() {
        val held = ActiveKey.Held(KEY)
        keys.value = LinkKeys(held)
        gate.received(signed(KEY, TIME), PEER, FIRST_SESSION)
        keys.value = LinkKeys(held, waiting = NEW_KEY)

        val result = gate.received(signed(KEY, TIME), PEER, FIRST_SESSION)

        result shouldBeEqualTo FrameVerdict.REPLAYED
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a frame heard WHEN its key is read again from the disk THEN the frame is still a replay`() {
        gate.received(signed(KEY, TIME), PEER, FIRST_SESSION)
        keys.value = LinkKeys(ActiveKey.Held(KEY.copyOf()))

        val result = gate.received(signed(KEY, TIME), PEER, FIRST_SESSION)

        result shouldBeEqualTo FrameVerdict.REPLAYED
    }

    @Test
    fun `GIVEN an active key WHEN an autopilot signs too far behind THEN its address is handed over`() =
        testScope.runTest {
            val asked = async(start = CoroutineStart.UNDISPATCHED) { gate.nextLagging() }
            gate.received(signed(KEY, TIME - MINUTE - 1), PEER, FIRST_SESSION)

            val result = asked.await()

            result shouldBeEqualTo VehicleTarget(SystemId(1), PEER)
        }

    @Test
    fun `GIVEN someone waiting WHEN any other frame comes THEN no address is handed over`() = testScope.runTest {
        val old = TIME - MINUTE - 1
        val asked = async(start = CoroutineStart.UNDISPATCHED) { gate.nextLagging() }
        listOf(
            raw(FRAME),
            signed(NEW_KEY, old),
            heartbeatFrom(systemId = 1, componentId = 154, KEY, time = old),
            heartbeatFrom(systemId = 255, componentId = 1, KEY, time = old),
            signed(KEY, TIME),
            signed(KEY, TIME),
            signed(KEY, old),
        ).forEach { gate.received(it, PEER, FIRST_SESSION) }
        listOf(ActiveKey.Loading, ActiveKey.None, ActiveKey.Lost).forEach { active ->
            keys.value = LinkKeys(active, waiting = NEW_KEY)
            gate.received(signed(NEW_KEY, old), PEER, FIRST_SESSION)
        }
        runCurrent()

        val result = asked.isCompleted

        result shouldBeEqualTo false
        asked.cancel()
    }

    @Test
    fun `GIVEN nobody waiting WHEN a vehicle signs too far behind THEN its address is forgotten`() = testScope.runTest {
        gate.received(signed(KEY, TIME - MINUTE - 1), PEER, FIRST_SESSION)
        val asked = async(start = CoroutineStart.UNDISPATCHED) { gate.nextLagging() }
        runCurrent()

        val result = asked.isCompleted

        result shouldBeEqualTo false
        asked.cancel()
    }

    @Tag("REQ-064")
    @Test
    fun `GIVEN a vehicle an hour ahead WHEN its signed frame comes THEN this GCS signs with its time`() {
        gate.received(signed(KEY, TIME + HOUR), PEER, FIRST_SESSION)

        val result = clock.next()

        result shouldBeEqualTo TIME + HOUR
    }

    @Tag("REQ-064")
    @Test
    fun `GIVEN frames unsigned, of another key or damaged WHEN they come THEN this GCS keeps its time`() {
        val ahead = listOf(raw(FRAME), signed(NEW_KEY, TIME + HOUR), damaged(signed(KEY, TIME + HOUR)))
        ahead.forEach { gate.received(it, PEER, FIRST_SESSION) }

        val result = clock.next()

        result shouldBeEqualTo TIME
    }

    @Tag("REQ-064")
    @Test
    fun `GIVEN no active key WHEN a signed frame comes THEN this GCS keeps its time`() {
        listOf(ActiveKey.Loading, ActiveKey.None, ActiveKey.Lost).forEach { active ->
            keys.value = LinkKeys(active, waiting = KEY)
            gate.received(signed(KEY, TIME + HOUR), PEER, FIRST_SESSION)
        }

        val result = clock.next()

        result shouldBeEqualTo TIME
    }

    @Tag("REQ-064")
    @Test
    fun `GIVEN a key not read yet WHEN waiting for it THEN it ends once there is one or none`() = testScope.runTest {
        val answers = listOf(ActiveKey.None, ActiveKey.Lost, ActiveKey.Held(KEY))

        val result = answers.map { answer ->
            keys.value = LinkKeys(ActiveKey.Loading)
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { gate.awaitRead() }
            val before = waiting.isCompleted
            keys.value = LinkKeys(answer)
            runCurrent()
            before to waiting.isCompleted
        }

        result shouldBeEqualTo List(3) { false to true }
    }

    private fun gateAt(now: Instant): LinkGate {
        clock = signingClock(temp, now)
        return linkGate(keys, clock, activeVehicle, tally, times, testScope.backgroundScope) { proved ->
            activated += proved.asList()
            stored.removeFirstOrNull() ?: KeyChangeResult.DONE
        }
    }

    private fun signed(key: ByteArray, time: Long, linkId: Int = 1) = raw(FrameSigner(key, linkId).sign(FRAME, time))

    private fun fromGroundStation(key: ByteArray, linkId: Int) = raw(FrameSigner(key, linkId).sign(GCS_FRAME, TIME))

    private fun heartbeatFrom(
        systemId: Int,
        componentId: Int,
        key: ByteArray,
        linkId: Int = 1,
        time: Long = TIME,
    ): RawFrame {
        val frame = MavlinkEncoder.encode(sequence = 0, systemId, componentId, VEHICLE_HEARTBEAT)
        return raw(FrameSigner(key, linkId).sign(frame, time))
    }

    private fun damaged(frame: RawFrame): RawFrame {
        val bytes = frame.bytes.copyOf()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        return raw(bytes)
    }

    private fun raw(bytes: ByteArray): RawFrame = MavlinkParser(MavlinkMessages).parseRaw(bytes).single()

    private companion object {
        val KEY = ByteArray(32) { it.toByte() }
        val NEW_KEY = ByteArray(32) { (it + 100).toByte() }
        val FRAME = readFixture("heartbeat/disarmed-stabilize.bin")
        val GCS_FRAME = readFixture("gcs/heartbeat-mission-planner.bin")
        val VEHICLE_HEARTBEAT = Heartbeat(
            type = 2,
            autopilot = 3,
            baseMode = 81,
            customMode = 0,
            systemStatus = 3,
            mavlinkVersion = 3,
        )
        val PEER = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
        val NOW: Instant = Instant.parse("2026-12-16T12:00:00Z")

        /** [NOW] in units of 10 µs since 2015-01-01. */
        const val TIME = 37_735_200_000_000L
        const val MINUTE = 6_000_000L
        const val HOUR = 360_000_000L

        /** When `signing/session.tlog` starts: 37 735 014 783 449 in the same units. */
        val SESSION_TIME: Instant = Instant.parse("2015-01-01T00:00:00Z").plusMillis(377_350_147_834)
    }
}
