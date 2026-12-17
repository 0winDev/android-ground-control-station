package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.FrameAges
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
        times = FrameTimes(DeviceClock(time))
    }

    @Test
    fun `GIVEN frames of one system WHEN asked for another's THEN they do not count`() {
        times.arrived(FrameVerdict.VERIFIED, systemId = 2)

        val result = listOf(SystemId(1), SystemId(2)).map(times::of)

        result shouldBeEqualTo listOf(FrameAges(), FrameAges(verified = 0.seconds))
    }

    @Test
    fun `GIVEN no active vehicle WHEN asked THEN the last frame of any system counts`() {
        times.arrived(FrameVerdict.VERIFIED, systemId = 7)
        time += 1.seconds
        times.arrived(FrameVerdict.NOT_VERIFIED, systemId = 9)
        time += 2.seconds

        val result = times.of(systemId = null)

        result shouldBeEqualTo FrameAges(verified = 3.seconds, signedWithoutKey = 2.seconds)
    }

    @Test
    fun `GIVEN every other verdict WHEN such frames come THEN none counts as signed`() {
        val others = FrameVerdict.entries - FrameVerdict.VERIFIED - FrameVerdict.NOT_VERIFIED
        others.forEach { times.arrived(it, systemId = 1) }

        val result = times.of(SystemId(1))

        result shouldBeEqualTo FrameAges()
    }

    @Test
    fun `GIVEN frames that came WHEN cleared THEN none is remembered`() {
        listOf(FrameVerdict.VERIFIED, FrameVerdict.NOT_VERIFIED).forEach { times.arrived(it, systemId = 255) }

        times.clear()

        listOf(SystemId(255), null).map(times::of) shouldBeEqualTo listOf(FrameAges(), FrameAges())
    }
}
