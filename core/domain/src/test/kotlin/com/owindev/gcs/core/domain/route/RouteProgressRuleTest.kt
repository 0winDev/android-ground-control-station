package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.invoking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.amshove.kluent.shouldThrow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-060")
class RouteProgressRuleTest {

    private val clock = TestTimeSource()

    private lateinit var rule: RouteProgressRule

    @BeforeEach
    fun setUp() {
        rule = RouteProgressRule()
    }

    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3, 4, 5, 6, 7])
    fun `GIVEN each item SITL flew of its 7 WHEN following THEN it is current and the ones before it are completed`(
        seq: Int,
    ) {
        val telemetry = missionCurrent(seq, total = SITL_TOTAL, running = true)

        val result = rule.progressOf(telemetry)

        result shouldBeEqualTo RouteProgress(current = seq, completed = seq - 1, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN a mission running at item 0 WHEN following THEN there is no progress, never a negative count`() {
        val telemetry = missionCurrent(seq = 0, total = SITL_TOTAL, running = true)

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN the finished mission SITL named item 0 WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 0, total = SITL_TOTAL, running = false)

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an armed vehicle at item 1 not yet started WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 1, total = SITL_TOTAL, running = false)

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a running item just under 2 s old WHEN following THEN is its progress`() {
        val telemetry = missionCurrent(seq = 3, total = SITL_TOTAL, running = true)
        clock += MAX_AGE - 1.milliseconds

        val result = rule.progressOf(telemetry)

        result shouldBeEqualTo RouteProgress(current = 3, completed = 2, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN a running item exactly 2 s old WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 3, total = SITL_TOTAL, running = true)
        clock += MAX_AGE

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a vehicle that does not say its total WHEN following THEN the total is unknown, never 0`() {
        val telemetry = missionCurrent(seq = 2, total = null, running = true)

        val result = rule.progressOf(telemetry)

        result shouldBeEqualTo RouteProgress(current = 2, completed = 1, total = RouteTotal.Unknown)
    }

    @Test
    fun `GIVEN the last item WHEN following THEN is the progress`() {
        val telemetry = missionCurrent(seq = SITL_TOTAL, total = SITL_TOTAL, running = true)

        val result = rule.progressOf(telemetry)

        result shouldBeEqualTo RouteProgress(current = 7, completed = 6, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN an item past the total WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = SITL_TOTAL + 1, total = SITL_TOTAL, running = true)

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN telemetry without MISSION_CURRENT WHEN following THEN there is no progress`() {
        val telemetry = Telemetry(origin = DataOrigin.LIVE)

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN no telemetry at all WHEN following THEN there is no progress`() {
        val telemetry: Telemetry? = null

        val result = rule.progressOf(telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a maximum age of 0 WHEN building the rule THEN it is refused`() {
        val maxAge = Duration.ZERO

        val result = invoking { RouteProgressRule(maxAge) }

        result shouldThrow IllegalArgumentException::class
    }

    private fun missionCurrent(seq: Int, total: Int?, running: Boolean) = Telemetry(
        origin = DataOrigin.LIVE,
        missionCurrent = Timed(MissionCurrentItem(seq, total, running), clock.markNow()),
    )
}

/** The route flown in SITL for #155: take off, five waypoints and RTL, home excluded. */
private const val SITL_TOTAL = 7

private val MAX_AGE = 2.seconds
