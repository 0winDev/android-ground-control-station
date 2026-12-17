package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.FrameAges
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.SystemId
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-068")
class FrameTimesTest {

    private val time = TestTimeSource()

    private lateinit var times: FrameTimes

    @BeforeEach
    fun setUp() {
        times = FrameTimes(DeviceClock(time), LinkSecurityRule())
    }

    @Test
    fun `GIVEN frames of one system WHEN asked for another's THEN they do not count`() {
        arrived(FrameVerdict.VERIFIED, FrameVerdict.UNSIGNED, systemId = 2)

        val result = listOf(SystemId(1), SystemId(2)).map(times::of)

        result shouldBeEqualTo listOf(
            FrameAges(),
            FrameAges(verified = 0.seconds, rejected = mapOf(FrameRejection.UNSIGNED to 0.seconds)),
        )
    }

    @Test
    fun `GIVEN no active vehicle WHEN asked THEN the last frame of any autopilot counts`() {
        arrived(FrameVerdict.VERIFIED, systemId = 7)
        time += 1.seconds
        arrived(FrameVerdict.NOT_VERIFIED, FrameVerdict.UNSIGNED, systemId = 9)
        time += 2.seconds

        val result = times.of(systemId = null)

        result shouldBeEqualTo FrameAges(
            verified = 3.seconds,
            signedWithoutKey = 2.seconds,
            rejected = mapOf(FrameRejection.UNSIGNED to 2.seconds),
        )
    }

    @Test
    fun `GIVEN a system's other component WHEN its frames come THEN only its rejected ones count, for it alone`() {
        val verdicts = arrayOf(FrameVerdict.VERIFIED, FrameVerdict.NOT_VERIFIED, FrameVerdict.BAD_SIGNATURE)
        arrived(*verdicts, fromAutopilot = false)

        val result = listOf(SystemId(1), null).map(times::of)

        result shouldBeEqualTo listOf(
            FrameAges(rejected = mapOf(FrameRejection.BAD_SIGNATURE to 0.seconds)),
            FrameAges(),
        )
    }

    @Test
    fun `GIVEN each verdict WHEN one such frame comes THEN it counts as what it is, or as nothing`() {
        val expected = mapOf(
            FrameVerdict.VERIFIED to FrameAges(verified = 0.seconds),
            FrameVerdict.NOT_VERIFIED to FrameAges(signedWithoutKey = 0.seconds),
            FrameVerdict.TOO_OLD to FrameAges(clockBehind = 0.seconds),
            FrameVerdict.UNSIGNED to FrameAges(rejected = mapOf(FrameRejection.UNSIGNED to 0.seconds)),
            FrameVerdict.BAD_SIGNATURE to FrameAges(rejected = mapOf(FrameRejection.BAD_SIGNATURE to 0.seconds)),
            FrameVerdict.TOO_MANY_STREAMS to FrameAges(rejected = mapOf(FrameRejection.TOO_MANY_STREAMS to 0.seconds)),
        )

        val result = FrameVerdict.entries.associateWith { verdict ->
            times.clear()
            arrived(verdict)
            times.of(SystemId(1))
        }

        result shouldBeEqualTo FrameVerdict.entries.associateWith { expected[it] ?: FrameAges() }
    }

    @Test
    fun `GIVEN repeated frames WHEN the third comes within 10 s THEN they warn, and not before`() {
        val result = List(3) {
            time += 4.seconds
            arrived(FrameVerdict.REPLAYED)
            warned()
        }

        result shouldBeEqualTo listOf(false, false, true)
    }

    @Test
    fun `GIVEN one repeated frame every 6 s WHEN a minute passes THEN they never warn`() {
        val result = List(10) {
            time += 6.seconds
            arrived(FrameVerdict.REPLAYED)
            warned()
        }

        result shouldBeEqualTo List(10) { false }
    }

    @Test
    fun `GIVEN a vehicle that verifies WHEN old frames with its ID come THEN they are repeats, not its clock`() {
        arrived(FrameVerdict.VERIFIED, FrameVerdict.TOO_OLD, FrameVerdict.TOO_OLD, FrameVerdict.TOO_OLD)

        val result = times.of(SystemId(1))

        result shouldBeEqualTo FrameAges(
            verified = 0.seconds,
            rejected = mapOf(FrameRejection.REPEATED to 0.seconds),
        )
    }

    @Test
    fun `GIVEN a vehicle silent for 3 s WHEN it signs too far behind THEN it is its clock`() {
        arrived(FrameVerdict.VERIFIED)
        time += 3.seconds
        arrived(FrameVerdict.TOO_OLD)

        val result = times.of(SystemId(1)).clockBehind

        result shouldBeEqualTo 0.seconds
    }

    @Test
    fun `GIVEN frames that came WHEN cleared THEN none is remembered`() {
        FrameVerdict.entries.forEach { arrived(it, it, it, systemId = 255) }

        times.clear()
        arrived(FrameVerdict.REPLAYED, systemId = 255)

        listOf(SystemId(255), null).map(times::of) shouldBeEqualTo listOf(FrameAges(), FrameAges())
    }

    private fun warned() = FrameRejection.REPEATED in times.of(SystemId(1)).rejected

    private fun arrived(vararg verdicts: FrameVerdict, systemId: Int = 1, fromAutopilot: Boolean = true) =
        verdicts.forEach { times.arrived(it, systemId, fromAutopilot) }
}
