package com.owindev.gcs.data.vehicle.state

import android.util.Log
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TrailRule
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.FrameSigner
import com.owindev.gcs.core.testing.readFixture
import com.owindev.gcs.core.transport.Datagram
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.core.transport.UdpTransport
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.recording.ignoringRecorder
import com.owindev.gcs.data.vehicle.replay.PipelineClock
import com.owindev.gcs.data.vehicle.signing.ActiveKey
import com.owindev.gcs.data.vehicle.signing.LinkKeys
import com.owindev.gcs.data.vehicle.signing.linkGate
import com.owindev.gcs.data.vehicle.signing.signingClock
import com.owindev.gcs.data.vehicle.telemetry.TelemetryRequester
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The vehicle repository behind a link with a signing key, from the datagrams to the HEARTBEATs this GCS sends. */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-066")
class SignedLinkTest {

    @TempDir
    lateinit var temp: File

    private val testScope = TestScope()
    private val transport: UdpTransport = mockk()
    private val telemetryRequester: TelemetryRequester = mockk()
    private val activeVehicle = ActiveVehicle()
    private val keys = MutableStateFlow(LinkKeys(ActiveKey.Held(KEY)))
    private val sentAt = mutableListOf<Long>()

    private lateinit var repository: DefaultVehicleRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        coEvery { telemetryRequester.run(any(), any()) } coAnswers { awaitCancellation() }
        coEvery { transport.send(any(), any()) } coAnswers {
            sentAt += testScope.testScheduler.currentTime
            SendResult.Sent
        }
        repository = testScope.repositoryOn(
            transport = transport,
            telemetryRequester = telemetryRequester,
            telemetryStore = TelemetryStore(TrailRule(StalenessRule()), activeVehicle),
            activeVehicle = activeVehicle,
            session = LinkSession(
                live = transport,
                scope = testScope.backgroundScope,
                timeSource = testScope.testScheduler.timeSource,
                pipelineClock = PipelineClock(testScope.testScheduler.timeSource),
                recorder = ignoringRecorder(),
                activeVehicle = activeVehicle,
                gate = linkGate(keys, signingClock(temp, Instant.EPOCH), activeVehicle),
            ),
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Tag("REQ-017")
    @Tag("REQ-021")
    @Test
    fun `GIVEN a verified vehicle WHEN only unsigned HEARTBEATs follow THEN it is LOST at 3 s and ours stop`() =
        testScope.runTest {
            every { transport.datagrams() } returns flow {
                emit(Datagram(SIGNED, SYSTEM_1_ADDRESS))
                while (true) {
                    delay(SECOND)
                    emit(Datagram(UNSIGNED, SYSTEM_1_ADDRESS))
                }
            }
            repository.vehicles.launchIn(backgroundScope)
            delay(LOST_AFTER - 1)
            val before = repository.vehicles.value.getValue(SYSTEM_1).link
            delay(WELL_PAST_TIMEOUT)

            val result = repository.vehicles.value.getValue(SYSTEM_1).link

            before shouldBeEqualTo VehicleLink.CONNECTED
            result shouldBeEqualTo VehicleLink.LOST
            sentAt.last() shouldBeEqualTo LOST_AFTER - SECOND
        }

    @Tag("REQ-067")
    @Test
    fun `GIVEN a forged address taken while a key waited WHEN it is active THEN commands only take the signed one`() =
        testScope.runTest {
            keys.value = LinkKeys(ActiveKey.None, waiting = KEY)
            every { transport.datagrams() } returns flow {
                emit(Datagram(UNSIGNED, SYSTEM_2_ADDRESS))
                emit(Datagram(readFixture(SYSTEM_2_LOITER), SYSTEM_2_ADDRESS))
                delay(SECOND)
                emit(Datagram(SIGNED, SYSTEM_1_ADDRESS))
                awaitCancellation()
            }
            repository.vehicles.launchIn(backgroundScope)
            runCurrent()
            val forged = repository.routeTo(SYSTEM_1)
            keys.value = LinkKeys(ActiveKey.Held(KEY))
            runCurrent()
            val dropped = repository.vehicles.value
            val droppedRoute = repository.routeTo(SYSTEM_1)
            delay(SECOND + 1)

            val result = repository.routeTo(SYSTEM_1)

            forged shouldBeEqualTo CommandRoute.Open(SYSTEM_2_ADDRESS)
            dropped.mapValues { (_, vehicle) -> vehicle.link } shouldBeEqualTo mapOf(SYSTEM_1 to VehicleLink.LOST)
            droppedRoute shouldBeEqualTo CommandRoute.Closed(NotSentReason.LinkLost)
            result shouldBeEqualTo CommandRoute.Open(SYSTEM_1_ADDRESS)
        }

    private companion object {
        const val SECOND = 1_000L
        const val LOST_AFTER = 3_000L
        const val TIME = 37_735_200_000_000L
        val KEY = ByteArray(32) { it.toByte() }
        val UNSIGNED = readFixture(DISARMED_STABILIZE)
        val SIGNED = FrameSigner(KEY, linkId = 1).sign(UNSIGNED, TIME)
    }
}
