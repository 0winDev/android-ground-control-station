package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.time.DeviceClock
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-066")
class FrameTallyTest {

    private val time = TestTimeSource()
    private val lines = mutableListOf<String>()

    private lateinit var tally: FrameTally

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } answers {
            lines += secondArg<String>()
            0
        }
        tally = FrameTally(DeviceClock(time))
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN a flood of rejected frames WHEN counted THEN each reason is logged once per period with its count`() {
        repeat(100) { tally.count(FrameVerdict.UNSIGNED, systemId = 1) }
        tally.count(FrameVerdict.REPLAYED, systemId = 1)
        time += FrameTally.LOG_PERIOD - 1.milliseconds
        tally.count(FrameVerdict.UNSIGNED, systemId = 1)
        time += 1.milliseconds

        tally.count(FrameVerdict.UNSIGNED, systemId = 7)

        lines shouldBeEqualTo listOf(
            "Frames rejected, UNSIGNED: 1 so far, the last one from system 1",
            "Frames rejected, REPLAYED: 1 so far, the last one from system 1",
            "Frames rejected, UNSIGNED: 102 so far, the last one from system 7",
        )
    }

    @Test
    fun `GIVEN accepted frames WHEN counted THEN only the signed ones nobody verified are logged`() {
        listOf(FrameVerdict.VERIFIED, FrameVerdict.NO_KEY_NEEDED).forEach { tally.count(it, systemId = 1) }

        tally.count(FrameVerdict.NOT_VERIFIED, systemId = 1)

        lines shouldBeEqualTo listOf("Frames accepted, NOT_VERIFIED: 1 so far, the last one from system 1")
    }

    @Test
    fun `GIVEN every system ID and verdict WHEN counted THEN each has its own count`() {
        val verdicts = FrameVerdict.entries
        verdicts.forEach { verdict -> (0..255).forEach { tally.count(verdict, it) } }

        val result = verdicts.flatMap { verdict -> (0..255).map { tally.of(verdict, it) } }.distinct()

        result shouldBeEqualTo listOf(1L)
    }
}
