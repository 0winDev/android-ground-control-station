package com.owindev.gcs.data.vehicle.signing

import app.cash.turbine.test
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurity
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.data.vehicle.link.FIRST_SESSION
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.link.SessionId
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
@Tag("REQ-068")
class DefaultLinkSecurityRepositoryTest {

    private val testScope = TestScope()
    private val state = MutableStateFlow(SigningKeyState.ACTIVE)
    private val sessionId = MutableStateFlow(FIRST_SESSION)
    private val activeVehicle = ActiveVehicle()
    private val times = FrameTimes(DeviceClock(testScope.testScheduler.timeSource), LinkSecurityRule())
    private val keys: SigningKeyRepository = mockk()
    private val session: LinkSession = mockk()

    private lateinit var repository: DefaultLinkSecurityRepository

    @BeforeEach
    fun setUp() {
        every { keys.state } returns state
        every { session.session } returns sessionId
        activeVehicle.pinFirst(SystemId(1), FIRST_SESSION)
        repository = DefaultLinkSecurityRepository(keys, times, activeVehicle, session, LinkSecurityRule())
    }

    @Test
    fun `GIVEN a signed link WHEN its frames stop THEN it stops being signed by itself`() = testScope.runTest {
        times.arrived(FrameVerdict.VERIFIED, systemId = 1, fromAutopilot = true)
        repository.security.test {
            val first = awaitItem()

            val result = listOf(first, awaitItem()).map { it.status }

            result shouldBeEqualTo listOf(LinkSecurityStatus.SIGNED, LinkSecurityStatus.NOTHING_VERIFIED)
            testScheduler.currentTime shouldBeEqualTo 3.seconds.inWholeMilliseconds
        }
    }

    @Test
    fun `GIVEN another system that verifies WHEN the active vehicle does not THEN the link is not signed`() =
        testScope.runTest {
            times.arrived(FrameVerdict.VERIFIED, systemId = 2, fromAutopilot = true)

            repository.security.test {
                val result = awaitItem()

                result shouldBeEqualTo LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED)
            }
        }

    @Test
    fun `GIVEN frames that keep verifying WHEN a minute passes THEN nothing more is told`() = testScope.runTest {
        repository.security.test {
            skipItems(1)
            repeat(60) {
                times.arrived(FrameVerdict.VERIFIED, systemId = 1, fromAutopilot = true)
                delay(1.seconds)
            }

            val result = awaitItem()

            result shouldBeEqualTo LinkSecurity(LinkSecurityStatus.SIGNED)
            expectNoEvents()
        }
    }

    @Test
    fun `GIVEN a signed link WHEN a replay starts THEN it is neither signed nor unsigned`() = testScope.runTest {
        times.arrived(FrameVerdict.VERIFIED, systemId = 1, fromAutopilot = true)
        repository.security.test {
            skipItems(1)

            sessionId.value = SessionId(DataOrigin.REPLAY, epoch = 2)
            val result = awaitItem()

            result shouldBeEqualTo LinkSecurity.UNKNOWN
        }
    }

    @Test
    fun `GIVEN a minute of rejected frames WHEN it ends THEN its one warning ends by itself 10 s later`() =
        testScope.runTest {
            repository.security.test {
                val before = awaitItem()
                repeat(600) {
                    FLOOD.forEach { times.arrived(it, systemId = 1, fromAutopilot = true) }
                    delay(100.milliseconds)
                }
                val warned = awaitItem()
                val end = testScheduler.currentTime

                val result = listOf(before, warned, awaitItem()).map { it.rejection }

                result shouldBeEqualTo listOf(null, FrameRejection.BAD_SIGNATURE, null)
                (testScheduler.currentTime - end) shouldBeEqualTo 10.seconds.inWholeMilliseconds
            }
        }

    @Test
    fun `GIVEN other systems' rejected frames WHEN there is an active vehicle THEN nothing is warned of`() =
        testScope.runTest {
            FLOOD.forEach { times.arrived(it, systemId = 2, fromAutopilot = true) }
            times.arrived(FrameVerdict.TOO_OLD, systemId = 2, fromAutopilot = true)

            repository.security.test {
                val result = awaitItem()

                result shouldBeEqualTo LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED)
            }
        }

    private companion object {
        val FLOOD = listOf(FrameVerdict.UNSIGNED, FrameVerdict.BAD_SIGNATURE, FrameVerdict.REPLAYED)
    }
}
