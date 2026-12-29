package com.owindev.gcs.data.cot

import android.util.Log
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import com.owindev.gcs.core.domain.cot.CotStopReason
import com.owindev.gcs.core.domain.telemetry.GpsFixType
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReader
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.core.transport.UdpSender
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.IOException
import java.net.InetSocketAddress
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.amshove.kluent.shouldBeEmpty
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeTrue
import org.amshove.kluent.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** In virtual time; the UDP sender is the only double besides the vehicle, the encoder and the rule are the real ones. */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-070")
class CotSenderTest {

    private val testScope = TestScope()
    private val timeSource: TimeSource.WithComparableMarks = testScope.testTimeSource
    private val settings = FakeSettings(ON)
    private val vehicle: ActiveVehicleReader = mockk()
    private val udp: UdpSender = mockk()
    private val sent = mutableListOf<Pair<Long, InetSocketAddress>>()
    private val events = mutableListOf<String>()
    private val logged = mutableListOf<String>()

    private lateinit var sender: CotSender

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), capture(logged)) } returns 0
        every { Log.e(any(), capture(logged)) } returns 0
        every { udp.close() } just runs
        every { vehicle.read() } answers { fresh() }
        udpAnswers { SendResult.Sent }
        sender = CotSender(
            settings = settings,
            vehicle = vehicle,
            rule = CotPositionRule(LinkLossRule(), StalenessRule()),
            encoder = CotEncoder(INSTALLATION),
            sender = udp,
            clock = Clock.fixed(Instant.parse("2026-12-24T10:00:00.250Z"), ZoneOffset.UTC),
            ioDispatcher = StandardTestDispatcher(testScope.testScheduler),
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN the output on and a fresh vehicle WHEN 3 s pass THEN an event a second goes to the destination`() =
        testScope.runTest {
            backgroundScope.launch { sender.run() }

            advanceTimeBy(3.seconds)
            val result = sent

            result shouldBeEqualTo listOf(0L to DESTINATION, 1_000L to DESTINATION, 2_000L to DESTINATION)
            sender.state.value shouldBeEqualTo CotOutputState.Sending
        }

    @Test
    fun `GIVEN a callsign WHEN sending THEN the event carries it`() = testScope.runTest {
        settings.set(ON.copy(callsign = checkNotNull(CotCallsign.of("HALCON"))))
        backgroundScope.launch { sender.run() }

        runCurrent()
        val result = events.single()

        result shouldContain """callsign="HALCON""""
    }

    @Test
    fun `GIVEN the output never turned on WHEN time passes THEN nothing is sent`() = testScope.runTest {
        settings.set(CotSettings())
        backgroundScope.launch { sender.run() }

        advanceTimeBy(5.seconds)
        val result = sent

        result.shouldBeEmpty()
        sender.state.value shouldBeEqualTo CotOutputState.Off
    }

    @Test
    fun `GIVEN a destination with the output off WHEN time passes THEN nothing is sent`() = testScope.runTest {
        settings.set(ON.copy(enabled = false))
        backgroundScope.launch { sender.run() }

        advanceTimeBy(5.seconds)
        val result = sent

        result.shouldBeEmpty()
        sender.state.value shouldBeEqualTo CotOutputState.Off
    }

    @Test
    fun `GIVEN the output sending WHEN it is turned off THEN nothing more is sent`() = testScope.runTest {
        backgroundScope.launch { sender.run() }
        advanceTimeBy(2.seconds)

        settings.set(ON.copy(enabled = false))
        advanceTimeBy(5.seconds)
        val result = sent.size

        result shouldBeEqualTo 2
        sender.state.value shouldBeEqualTo CotOutputState.Off
        verifyOnce {
            udp.close()
        }
    }

    @Test
    fun `GIVEN the output turned off while an event is prepared WHEN it is ready THEN is not sent`() =
        testScope.runTest {
            every { vehicle.read() } answers {
                settings.set(ON.copy(enabled = false))
                fresh()
            }
            backgroundScope.launch { sender.run() }

            advanceTimeBy(2.seconds)
            val result = sent

            result.shouldBeEmpty()
        }

    @Test
    fun `GIVEN the output sending WHEN the destination changes THEN only the new one gets events`() =
        testScope.runTest {
            backgroundScope.launch { sender.run() }
            runCurrent()

            settings.set(ON.copy(destination = CotDestination.of("192.168.1.21", 6969)))
            advanceTimeBy(1.seconds)
            val result = sent.map { it.second }

            result shouldBeEqualTo listOf(DESTINATION, InetSocketAddress("192.168.1.21", 6969))
        }

    @Test
    fun `GIVEN nothing to read, as in a replay WHEN time passes THEN nothing is sent and it waits`() =
        testScope.runTest {
            every { vehicle.read() } returns null
            backgroundScope.launch { sender.run() }

            advanceTimeBy(5.seconds)
            val result = sent

            result.shouldBeEmpty()
            sender.state.value shouldBeEqualTo CotOutputState.WaitingForPosition
        }

    @Test
    fun `GIVEN a vehicle that falls silent WHEN its position reaches 1 s THEN is not sent again`() = testScope.runTest {
        val last = fresh()
        every { vehicle.read() } returns last
        backgroundScope.launch { sender.run() }

        advanceTimeBy(5.seconds)
        val result = sent.map { it.first }

        result shouldBeEqualTo listOf(0L)
        sender.state.value shouldBeEqualTo CotOutputState.WaitingForPosition
    }

    @Test
    fun `GIVEN a network that refuses every event WHEN 3 s pass THEN each second is tried once and logged once`() =
        testScope.runTest {
            udpAnswers { SendResult.Failed(IOException("sendto failed: $ADDRESS")) }
            backgroundScope.launch { sender.run() }

            advanceTimeBy(3.seconds)
            val result = sent.map { it.first }

            result shouldBeEqualTo listOf(0L, 1_000L, 2_000L)
            sender.state.value shouldBeEqualTo CotOutputState.NotSent
            logged shouldBeEqualTo listOf("A Cursor on Target event was not sent: java.io.IOException")
        }

    @Test
    fun `GIVEN a failed event WHEN the next one leaves THEN it is sending again`() = testScope.runTest {
        udpAnswers { if (sent.size == 1) SendResult.Failed(IOException()) else SendResult.Sent }
        backgroundScope.launch { sender.run() }

        advanceTimeBy(2.seconds)
        val result = sender.state.value

        result shouldBeEqualTo CotOutputState.Sending
    }

    @Test
    fun `GIVEN an unexpected error WHEN sending THEN only the output stops, visibly, naming no data`() =
        testScope.runTest {
            udpAnswers { error("$ADDRESS 40.4168") }
            val job = backgroundScope.launch { sender.run() }

            advanceTimeBy(5.seconds)
            val result = sender.state.value

            result shouldBeEqualTo CotOutputState.Stopped(CotStopReason.UNEXPECTED_ERROR)
            job.isActive.shouldBeTrue()
            sent.size shouldBeEqualTo 1
            logged.single().run { contains(ADDRESS) || contains("40.4168") } shouldBeEqualTo false
        }

    @Test
    fun `GIVEN a socket that fails to close WHEN the output is turned off THEN the app goes on`() = testScope.runTest {
        every { udp.close() } throws IllegalStateException(ADDRESS)
        val job = backgroundScope.launch { sender.run() }
        runCurrent()

        settings.set(ON.copy(enabled = false))
        runCurrent()
        val result = job.isActive

        result.shouldBeTrue()
        sender.state.value shouldBeEqualTo CotOutputState.Off
    }

    @Test
    fun `GIVEN an output that stopped WHEN it is turned off and on THEN sends again`() = testScope.runTest {
        udpAnswers { if (sent.size == 1) error("once") else SendResult.Sent }
        backgroundScope.launch { sender.run() }
        runCurrent()

        settings.set(ON.copy(enabled = false))
        runCurrent()
        settings.set(ON)
        runCurrent()
        val result = sender.state.value

        result shouldBeEqualTo CotOutputState.Sending
    }

    @Test
    fun `GIVEN the output sending WHEN the vehicle is heard from the destination THEN it stops and says why`() =
        testScope.runTest {
            val job = backgroundScope.launch { sender.run() }
            runCurrent()

            every { vehicle.read() } answers { fresh(ON_DESTINATION) }
            advanceTimeBy(2.seconds)
            every { vehicle.read() } answers { fresh() }
            advanceTimeBy(3.seconds)
            val result = sender.state.value

            result shouldBeEqualTo CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS)
            sent.map { it.first } shouldBeEqualTo listOf(0L)
            job.isActive.shouldBeTrue()
            logged.single().contains(ADDRESS) shouldBeEqualTo false
            verifyOnce {
                udp.close()
            }
        }

    @Test
    fun `GIVEN a vehicle at the destination without a fix WHEN judging THEN the output stops all the same`() =
        testScope.runTest {
            val unverified = readingAt(timeSource.markNow(), fixType = GpsFixType.NoFix, route = ON_DESTINATION)
            every { vehicle.read() } returns unverified
            backgroundScope.launch { sender.run() }

            runCurrent()
            val result = sender.state.value

            result shouldBeEqualTo CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS)
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN an output stopped at the vehicle's address WHEN the destination changes THEN sends to the new one`() =
        testScope.runTest {
            every { vehicle.read() } answers { fresh(ON_DESTINATION) }
            backgroundScope.launch { sender.run() }
            runCurrent()

            settings.set(ON.copy(destination = CotDestination.of(ADDRESS, 6969)))
            runCurrent()
            val result = sent.map { it.second }

            result shouldBeEqualTo listOf(InetSocketAddress(ADDRESS, 6969))
            sender.state.value shouldBeEqualTo CotOutputState.Sending
        }

    @Test
    fun `GIVEN an output stopped at the vehicle's address WHEN turned off and on THEN it is judged again`() =
        testScope.runTest {
            every { vehicle.read() } answers { fresh(ON_DESTINATION) }
            backgroundScope.launch { sender.run() }
            runCurrent()

            settings.set(ON.copy(enabled = false))
            runCurrent()
            settings.set(ON)
            runCurrent()
            val result = sender.state.value

            result shouldBeEqualTo CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS)
            sent.shouldBeEmpty()
        }

    @Test
    fun `GIVEN an event on its way WHEN the output is cancelled THEN it ends as cancelled, not as stopped`() =
        testScope.runTest {
            coEvery { udp.send(any(), any()) } coAnswers { awaitCancellation() }
            val job = launch { sender.run() }
            runCurrent()

            job.cancelAndJoin()
            val result = job.isCancelled

            result.shouldBeTrue()
            sender.state.value shouldBeEqualTo CotOutputState.Off
            logged.shouldBeEmpty()
        }

    @Test
    fun `GIVEN a cancellation thrown while sending WHEN it arrives THEN is never taken for an error`() =
        testScope.runTest {
            udpAnswers { throw CancellationException("cancelled") }
            backgroundScope.launch { sender.run() }

            runCurrent()
            val result = sender.state.value

            result shouldBeEqualTo CotOutputState.Off
            logged.shouldBeEmpty()
        }

    private fun fresh(): ActiveVehicleReading = readingAt(timeSource.markNow())

    private fun fresh(route: VehicleRoute): ActiveVehicleReading = readingAt(timeSource.markNow(), route = route)

    private fun udpAnswers(answer: () -> SendResult) {
        coEvery { udp.send(any(), any()) } answers {
            events += String(firstArg<ByteArray>())
            sent += testScope.testScheduler.currentTime to secondArg()
            answer()
        }
    }

    private class FakeSettings(initial: CotSettings) : CotSettingsRepository {

        override val settings = MutableStateFlow(initial)

        fun set(settings: CotSettings) {
            this.settings.value = settings
        }

        override suspend fun save(settings: CotSettings): Boolean = true.also { set(settings) }
    }

    private companion object {
        const val ADDRESS = "192.168.1.20"
        val DESTINATION = InetSocketAddress(ADDRESS, CotDestination.DEFAULT_PORT)
        val ON_DESTINATION = routeOn(RouteAddress(ADDRESS, CotDestination.DEFAULT_PORT))
        val ON = CotSettings(enabled = true, destination = CotDestination.of(ADDRESS, CotDestination.DEFAULT_PORT))
    }
}
