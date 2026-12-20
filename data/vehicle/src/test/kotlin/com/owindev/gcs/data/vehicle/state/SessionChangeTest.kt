package com.owindev.gcs.data.vehicle.state

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.link.UplinkHealth
import com.owindev.gcs.core.domain.message.PreArmRule
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TrailRule
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.testing.readFixture
import com.owindev.gcs.core.transport.Datagram
import com.owindev.gcs.core.transport.DatagramSource
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.core.transport.UdpTransport
import com.owindev.gcs.data.vehicle.link.DefaultUplinkRepository
import com.owindev.gcs.data.vehicle.link.GcsHeartbeatSender
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import com.owindev.gcs.data.vehicle.link.localNetworkAccess
import com.owindev.gcs.data.vehicle.link.uplinkOnTestClock
import com.owindev.gcs.data.vehicle.message.MessageStore
import com.owindev.gcs.data.vehicle.parameter.ParameterStore
import com.owindev.gcs.data.vehicle.recording.ignoringRecorder
import com.owindev.gcs.data.vehicle.replay.PipelineClock
import com.owindev.gcs.data.vehicle.replay.ReplayClock
import com.owindev.gcs.data.vehicle.signing.linkGate
import com.owindev.gcs.data.vehicle.signing.linkSigning
import com.owindev.gcs.data.vehicle.telemetry.TelemetryRequester
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * The vehicle repository across a change of link session (REQ-037), with the real session and a telemetry job that
 * never consumes its targets, so whatever the watchdog queues stays queued until a session change.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-037")
class SessionChangeTest {

    private val testScope = TestScope()
    private val transport: UdpTransport = mockk()
    private val telemetryRequester: TelemetryRequester = mockk()
    private val targets = mutableListOf<Flow<VehicleTarget?>>()
    private val activeVehicle = ActiveVehicle()
    private val uplink = DefaultUplinkRepository(testScope.testScheduler.timeSource)
    private val session = LinkSession(
        live = transport,
        scope = testScope.backgroundScope,
        timeSource = testScope.testScheduler.timeSource,
        pipelineClock = PipelineClock(testScope.testScheduler.timeSource),
        recorder = ignoringRecorder(),
        activeVehicle = activeVehicle,
        gate = linkGate(),
        localNetwork = localNetworkAccess(),
    )

    private lateinit var repository: DefaultVehicleRepository

    @BeforeEach
    fun setUp() {
        repository = DefaultVehicleRepository(
            session = session,
            timeSource = testScope.testScheduler.timeSource,
            rule = LinkLossRule(),
            heartbeatSender = GcsHeartbeatSender(
                GcsMessageSender(transport, ignoringRecorder(), session, linkSigning()),
                uplinkOnTestClock(),
            ),
            telemetryRequester = telemetryRequester,
            parameterRequester = idleParameterRequester(),
            laggingClockRequester = idleLaggingClockRequester(),
            telemetryStore = TelemetryStore(TrailRule(StalenessRule()), activeVehicle),
            messageStore = MessageStore(activeVehicle, PreArmRule()),
            parameterStore = ParameterStore(activeVehicle),
            uplink = uplink,
            activeVehicle = activeVehicle,
            scope = testScope.backgroundScope,
        )
    }

    @Test
    fun `GIVEN a request target still queued WHEN a replay comes and goes THEN the live link gets none of it`() =
        testScope.runTest {
            coEvery { telemetryRequester.run(capture(targets), any()) } coAnswers { awaitCancellation() }
            coEvery { transport.send(any(), any()) } returns SendResult.Sent
            every { transport.datagrams() } returns liveSocketWith(HEARTBEAT)
            repository.vehicles.launchIn(backgroundScope)
            delay(HEARD)
            session.replay(emptySource(), ReplayClock(testScheduler.timeSource))
            runCurrent()
            session.live()
            runCurrent()

            val result = targets.last().first()

            result shouldBeEqualTo null
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a vehicle heard WHEN a replay of the same system starts and ends THEN neither keeps the other's`() =
        testScope.runTest {
            coEvery { telemetryRequester.run(capture(targets), any()) } coAnswers { awaitCancellation() }
            coEvery { transport.send(any(), any()) } returns SendResult.Sent
            every { transport.datagrams() } returnsMany listOf(liveSocketWith(HEARTBEAT), emptyFlow())
            val recording: DatagramSource = mockk()
            every { recording.datagrams() } returns liveSocketWith(HEARTBEAT)
            repository.vehicles.launchIn(backgroundScope)
            delay(HEARD)
            session.replay(recording, ReplayClock(testScheduler.timeSource))
            runCurrent()
            val replayed = repository.vehicles.value.values.map { it.origin }
            session.live()
            runCurrent()

            val result = repository.vehicles.value

            replayed shouldBeEqualTo listOf(DataOrigin.REPLAY)
            result shouldBeEqualTo emptyMap()
        }

    @Tag("REQ-045")
    @Tag("REQ-048")
    @Test
    fun `GIVEN an answer and a command without answer WHEN a replay starts THEN the uplink is healthy`() =
        testScope.runTest {
            coEvery { telemetryRequester.run(capture(targets), any()) } coAnswers { awaitCancellation() }
            coEvery { transport.send(any(), any()) } returns SendResult.Sent
            every { transport.datagrams() } returns liveSocketWith(HEARTBEAT)
            repository.vehicles.launchIn(backgroundScope)
            delay(HEARD)
            uplink.commandAnswered(VEHICLE_ADDRESS)
            uplink.commandUnanswered(VEHICLE_ADDRESS)

            session.replay(emptySource(), ReplayClock(testScheduler.timeSource))
            runCurrent()

            uplink.health.value shouldBeEqualTo UplinkHealth.HEALTHY
        }
}

private fun liveSocketWith(fixture: String): Flow<Datagram> = flow {
    emit(Datagram(readFixture(fixture), VEHICLE_ADDRESS))
    awaitCancellation()
}

private const val HEARTBEAT = "heartbeat/disarmed-stabilize.bin"
private const val HEARD = 500L
private val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
