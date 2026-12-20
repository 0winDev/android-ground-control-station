package com.owindev.gcs.data.vehicle.link

import android.util.Log
import com.owindev.gcs.core.testing.readFixture
import com.owindev.gcs.core.testing.verifyNever
import com.owindev.gcs.core.testing.verifyOnce
import com.owindev.gcs.core.transport.Datagram
import com.owindev.gcs.core.transport.UdpTransport
import com.owindev.gcs.data.vehicle.recording.ignoringRecorder
import com.owindev.gcs.data.vehicle.replay.PipelineClock
import com.owindev.gcs.data.vehicle.signing.linkGate
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The live link under Android 17's local network permission (#232). */
@Tag("REQ-005")
class LinkSessionLocalNetworkTest {

    private val testScope = TestScope()
    private val transport: UdpTransport = mockk()
    private var permitted: () -> Boolean = { true }
    private val access = localNetworkAccess(permitted = { permitted() }, isPermissionError = { it === EPERM })

    private lateinit var session: LinkSession

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        session = LinkSession(
            live = transport,
            scope = testScope.backgroundScope,
            timeSource = testScope.testScheduler.timeSource,
            pipelineClock = PipelineClock(testScope.testScheduler.timeSource),
            recorder = ignoringRecorder(),
            activeVehicle = ActiveVehicle(),
            gate = linkGate(),
            localNetwork = access,
        )
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN the local network not allowed WHEN the link is observed THEN it is denied and no socket opens`() =
        testScope.runTest {
            every { transport.datagrams() } returns openWith(readFixture(DISARMED_STABILIZE))
            permitted = { false }
            access.refresh()

            session.whileOpen(session.status).launchIn(backgroundScope)
            delay(LONG_WAIT)
            val result = session.status.value

            result shouldBeEqualTo LinkStatus.LocalNetworkDenied
            verifyNever {
                transport.datagrams()
            }
        }

    @Test
    fun `GIVEN the local network not allowed WHEN it is allowed THEN the socket opens and reads the vehicle`() =
        testScope.runTest {
            every { transport.datagrams() } returns openWith(readFixture(DISARMED_STABILIZE))
            permitted = { false }
            access.refresh()
            val statuses = async(start = CoroutineStart.UNDISPATCHED) {
                session.whileOpen(session.status).take(4).toList()
            }

            delay(LONG_WAIT)
            permitted = { true }
            access.refresh()
            val result = statuses.await()

            result shouldBeEqualTo listOf(
                LinkStatus.Running(datagrams = 0),
                LinkStatus.LocalNetworkDenied,
                LinkStatus.Running(datagrams = 0),
                LinkStatus.Running(datagrams = 1),
            )
        }

    @Test
    fun `GIVEN the permission revoked WHEN the socket fails with EPERM THEN the link is denied and not retried`() =
        testScope.runTest {
            every { transport.datagrams() } returns flow {
                permitted = { false }
                throw EPERM
            }

            session.whileOpen(session.status).launchIn(backgroundScope)
            delay(LONG_WAIT)
            val result = session.status.value

            result shouldBeEqualTo LinkStatus.LocalNetworkDenied
            verifyOnce {
                transport.datagrams()
            }
        }

    @Test
    fun `GIVEN the permission allowed again as an EPERM is judged WHEN the link fails THEN it waits the backoff`() =
        testScope.runTest {
            val answers = listOf(false).iterator()
            permitted = { !answers.hasNext() || answers.next() }
            val calls = datagramsAnswering(failingWith(EPERM), openWith(readFixture(DISARMED_STABILIZE)))

            val result = session.whileOpen(session.status).take(3).toList()

            result shouldBeEqualTo listOf(
                LinkStatus.Running(datagrams = 0),
                LinkStatus.Failed(EPERM),
                LinkStatus.Recovering(datagrams = 1),
            )
            calls shouldBeEqualTo listOf(0L, RETRY_FIRST_MILLIS)
        }

    @Test
    fun `GIVEN a recovering link WHEN the permission is revoked THEN it stays denied and never turns Failed`() =
        testScope.runTest {
            datagramsAnswering(
                failingWith(SocketException()),
                flow {
                    emit(Datagram(readFixture(DISARMED_STABILIZE), VEHICLE_ADDRESS))
                    permitted = { false }
                    throw EPERM
                },
            )

            session.whileOpen(session.status).launchIn(backgroundScope)
            delay(LONG_WAIT)
            val result = session.status.value

            result shouldBeEqualTo LinkStatus.LocalNetworkDenied
        }

    @Test
    fun `GIVEN the permission held WHEN the socket fails with EPERM THEN the link is Failed`() = testScope.runTest {
        every { transport.datagrams() } returns failingWith(EPERM)

        val result = session.whileOpen(session.status).take(2).toList()

        result shouldBeEqualTo listOf(LinkStatus.Running(datagrams = 0), LinkStatus.Failed(EPERM))
    }

    private fun TestScope.datagramsAnswering(vararg flows: Flow<Datagram>): List<Long> {
        val calls = mutableListOf<Long>()
        val start = testScheduler.timeSource.markNow()
        val queue = ArrayDeque(flows.toList())
        every { transport.datagrams() } answers {
            calls += start.elapsedNow().inWholeMilliseconds
            if (queue.size > 1) queue.removeFirst() else queue.first()
        }
        return calls
    }
}

private val EPERM = SocketException("recvfrom failed: EPERM (Operation not permitted)")
private val VEHICLE_ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_560)
private const val DISARMED_STABILIZE = "heartbeat/disarmed-stabilize.bin"
private const val GAP_MILLIS = 100L
private const val RETRY_FIRST_MILLIS = 1_000L
private const val LONG_WAIT = 60_000L

private fun openWith(datagram: ByteArray): Flow<Datagram> = flow {
    delay(GAP_MILLIS)
    emit(Datagram(datagram, VEHICLE_ADDRESS))
    awaitCancellation()
}

private fun failingWith(failure: Throwable): Flow<Datagram> = flow { throw failure }
