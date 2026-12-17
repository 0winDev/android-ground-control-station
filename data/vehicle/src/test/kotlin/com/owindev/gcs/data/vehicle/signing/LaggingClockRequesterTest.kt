package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.MavlinkMessage.ParamRequestRead
import com.owindev.gcs.core.transport.SendResult
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.VehicleTarget
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The pause between reads, on a gate whose late vehicles come one every 1.1 s from two addresses in turn. */
@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-066")
class LaggingClockRequesterTest {

    private val testScope = TestScope()
    private val lagging = Channel<VehicleTarget>(Channel.RENDEZVOUS)
    private val gate: LinkGate = mockk()
    private val sender: GcsMessageSender = mockk()
    private val sent = mutableListOf<Triple<Long, ParamRequestRead, InetSocketAddress>>()

    private lateinit var requester: LaggingClockRequester

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        coEvery { gate.nextLagging() } coAnswers { lagging.receive() }
        requester = LaggingClockRequester(gate, sender)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN two addresses behind WHEN their frames keep coming THEN one read goes out every 5 s in total`() =
        testScope.runTest {
            sendingWith(SendResult.Sent)
            backgroundScope.launch { requester.run() }
            lagFor(millis = 13_200)

            val result = sent.map { (at, request, to) -> Triple(at, request.targetSystem, to) }

            result shouldBeEqualTo listOf(
                Triple(1_100L, 1, addressOf(14_561)),
                Triple(6_600L, 2, addressOf(14_562)),
                Triple(12_100L, 1, addressOf(14_561)),
            )
        }

    @Test
    fun `GIVEN a vehicle behind WHEN it is asked THEN BATT_MONITOR goes to its autopilot at that address`() =
        testScope.runTest {
            sendingWith(SendResult.Sent)
            backgroundScope.launch { requester.run() }
            lagFor(millis = 2_200)

            val result = sent.single()

            result shouldBeEqualTo Triple(
                1_100L,
                ParamRequestRead(targetSystem = 1, targetComponent = 1, paramId = "BATT_MONITOR"),
                addressOf(14_561),
            )
        }

    @Test
    fun `GIVEN a read that did not leave WHEN frames keep coming THEN the next one still waits 5 s`() =
        testScope.runTest {
            sendingWith(SendResult.NotOpen)
            backgroundScope.launch { requester.run() }
            lagFor(millis = 7_700)

            val result = sent.map { (at) -> at }

            result shouldBeEqualTo listOf(1_100L, 6_600L)
        }

    private fun sendingWith(result: SendResult) {
        coEvery { sender.send(any<ParamRequestRead>(), any(), signedOnly = true) } coAnswers {
            sent += Triple(testScope.currentTime, firstArg(), secondArg())
            result
        }
    }

    private suspend fun lagFor(millis: Long) {
        repeat((millis / GAP).toInt()) { turn ->
            delay(GAP)
            lagging.trySend(VehicleTarget(SystemId(1 + turn % 2), addressOf(14_561 + turn % 2)))
        }
    }

    private fun addressOf(port: Int) = InetSocketAddress(InetAddress.getLoopbackAddress(), port)

    private companion object {
        const val GAP = 1_100L
    }
}
