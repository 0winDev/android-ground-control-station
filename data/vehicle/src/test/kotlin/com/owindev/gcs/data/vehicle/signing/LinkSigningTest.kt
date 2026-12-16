package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.mavlink.FrameSigner
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.MavlinkParser
import com.owindev.gcs.core.mavlink.RawFrame
import com.owindev.gcs.core.testing.coVerifyOnce
import com.owindev.gcs.core.testing.readFixture
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-064")
class LinkSigningTest {

    @TempDir
    lateinit var temp: File

    private val keys = MutableStateFlow(LinkKeys(ActiveKey.Held(KEY)))

    private lateinit var signing: LinkSigning

    @BeforeEach
    fun setUp() {
        signing = signingOn(signingClock(temp, NOW))
    }

    @Test
    fun `GIVEN an active key WHEN frames go out THEN each is signed with link ID 100 and a later time`() = runTest {
        val frames = List(2) { FRAME }

        val result = frames.map { signing.outgoing(it)?.asList() }

        result shouldBeEqualTo listOf(
            FrameSigner(KEY, linkId = 100).sign(FRAME, TIME).asList(),
            FrameSigner(KEY, linkId = 100).sign(FRAME, TIME + 1).asList(),
        )
    }

    @Test
    fun `GIVEN each state of the key WHEN a frame goes out THEN it is signed, as it is, or does not leave`() = runTest {
        val states = listOf(
            LinkKeys(ActiveKey.Loading),
            LinkKeys(ActiveKey.None),
            LinkKeys(ActiveKey.None, waiting = NEW_KEY),
            LinkKeys(ActiveKey.Held(KEY)),
            LinkKeys(ActiveKey.Held(KEY), waiting = NEW_KEY),
            LinkKeys(ActiveKey.Lost),
            LinkKeys(ActiveKey.Lost, waiting = NEW_KEY),
        )

        val result = states.map { state ->
            keys.value = state
            signing.outgoing(FRAME)?.asList()
        }

        result shouldBeEqualTo listOf(
            null,
            FRAME.asList(),
            FRAME.asList(),
            FrameSigner(KEY, linkId = 100).sign(FRAME, TIME).asList(),
            FrameSigner(KEY, linkId = 100).sign(FRAME, TIME + 1).asList(),
            null,
            null,
        )
    }

    @Test
    fun `GIVEN a key replaced WHEN a frame goes out THEN the new one signs it, later than the old one's`() = runTest {
        signing.outgoing(FRAME)
        keys.value = LinkKeys(ActiveKey.Held(NEW_KEY))

        val result = signing.outgoing(FRAME)

        result?.asList() shouldBeEqualTo FrameSigner(NEW_KEY, linkId = 100).sign(FRAME, TIME + 1).asList()
    }

    @Test
    fun `GIVEN no time left to sign with WHEN a frame goes out THEN it does not leave`() = runTest {
        val spent: SigningClock = mockk()
        every { spent.next() } returns null

        val result = signingOn(spent).outgoing(FRAME)

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a vehicle an hour ahead WHEN its signed frame comes THEN the next frame out has its time`() = runTest {
        signing.received(vehicleFrame(KEY, TIME + HOUR))

        val result = signing.outgoing(FRAME)

        result?.asList() shouldBeEqualTo FrameSigner(KEY, linkId = 100).sign(FRAME, TIME + HOUR).asList()
    }

    @Test
    fun `GIVEN frames unsigned, of another key or cut WHEN they come THEN the next frame out keeps its time`() =
        runTest {
            signing.received(raw(FRAME))
            signing.received(vehicleFrame(NEW_KEY, TIME + HOUR))
            signing.received(damaged(vehicleFrame(KEY, TIME + HOUR)))

            val result = signing.outgoing(FRAME)

            result?.asList() shouldBeEqualTo FrameSigner(KEY, linkId = 100).sign(FRAME, TIME).asList()
        }

    @Test
    fun `GIVEN no active key WHEN a signed frame comes THEN its time counts for nothing later`() = runTest {
        val inactive = listOf(
            LinkKeys(ActiveKey.Loading),
            LinkKeys(ActiveKey.None, waiting = KEY),
            LinkKeys(ActiveKey.Lost, waiting = KEY),
        )
        inactive.forEach { state ->
            keys.value = state
            signing.received(vehicleFrame(KEY, TIME + HOUR))
        }
        keys.value = LinkKeys(ActiveKey.Held(KEY))

        val result = signing.outgoing(FRAME)

        result?.asList() shouldBeEqualTo FrameSigner(KEY, linkId = 100).sign(FRAME, TIME).asList()
    }

    @Test
    fun `GIVEN a key not read yet WHEN waiting for it THEN it ends once there is one or none`() = runTest {
        val answers = listOf(ActiveKey.None, ActiveKey.Lost, ActiveKey.Held(KEY))

        val result = answers.map { answer ->
            keys.value = LinkKeys(ActiveKey.Loading)
            val waiting = launch(start = CoroutineStart.UNDISPATCHED) { signing.awaitRead() }
            val before = waiting.isCompleted
            keys.value = LinkKeys(answer)
            runCurrent()
            before to waiting.isCompleted
        }

        result shouldBeEqualTo List(3) { false to true }
    }

    @Test
    fun `GIVEN a key replaced WHEN a frame signed with the new one comes THEN the next frame out has its time`() =
        runTest {
            signing.received(vehicleFrame(KEY, TIME))
            keys.value = LinkKeys(ActiveKey.Held(NEW_KEY))
            signing.received(vehicleFrame(NEW_KEY, TIME + HOUR))

            val result = signing.outgoing(FRAME)

            result?.asList() shouldBeEqualTo FrameSigner(NEW_KEY, linkId = 100).sign(FRAME, TIME + HOUR).asList()
        }

    @Test
    fun `GIVEN each key read WHEN waiting for it THEN only an active one reads the signing time`() = runTest {
        val clock: SigningClock = mockk()
        coEvery { clock.load() } just runs

        listOf(ActiveKey.None, ActiveKey.Lost, ActiveKey.Held(KEY)).forEach { key ->
            keys.value = LinkKeys(key)
            signingOn(clock).awaitRead()
        }

        coVerifyOnce {
            clock.load()
        }
    }

    @Test
    fun `GIVEN an active key and then none WHEN preparing a frame THEN only the key's needs the disk`() = runTest {
        val clock: SigningClock = mockk()
        coEvery { clock.prepare() } just runs
        val prepared = signingOn(clock).also { it.prepare() }
        keys.value = LinkKeys(ActiveKey.None)

        prepared.prepare()

        coVerifyOnce {
            clock.prepare()
        }
    }

    private fun signingOn(clock: SigningClock) = LinkSigning(keys, clock)

    private fun vehicleFrame(key: ByteArray, timestamp: Long) = raw(FrameSigner(key, linkId = 1).sign(FRAME, timestamp))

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
        val NOW: Instant = Instant.parse("2026-12-16T12:00:00Z")
        const val TIME = 37_735_200_000_000L
        const val HOUR = 360_000_000L
    }
}
