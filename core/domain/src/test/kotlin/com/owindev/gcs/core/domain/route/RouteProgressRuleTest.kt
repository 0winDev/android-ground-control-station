package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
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
        val telemetry = missionCurrent(seq, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo RouteProgress(current = seq, completed = seq - 1, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN a mission active at item 0 WHEN following THEN there is no progress, never a negative count`() {
        val telemetry = missionCurrent(seq = 0, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN the finished mission SITL named item 0 WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 0, total = SITL_TOTAL, active = false)

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN item 1 outside AUTO WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 1, total = SITL_TOTAL, active = false)

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an active item just under 2 s old WHEN following THEN is its progress`() {
        val telemetry = missionCurrent(seq = 3, total = SITL_TOTAL, active = true)
        clock += MAX_AGE - 1.milliseconds

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo RouteProgress(current = 3, completed = 2, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    @Tag("REQ-026")
    fun `GIVEN an active item exactly 2 s old WHEN following THEN is stale by that age`() {
        val telemetry = missionCurrent(seq = 3, total = SITL_TOTAL, active = true)
        clock += MAX_AGE

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo
            RouteProgress(current = 3, completed = 2, total = RouteTotal.Known(SITL_TOTAL), staleFor = MAX_AGE)
    }

    @Test
    fun `GIVEN a vehicle that does not say its total WHEN following THEN the total is unknown, never 0`() {
        val telemetry = missionCurrent(seq = 2, total = null, active = true)

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo RouteProgress(current = 2, completed = 1, total = RouteTotal.Unknown)
    }

    @Test
    fun `GIVEN the last item WHEN following THEN is the progress`() {
        val telemetry = missionCurrent(seq = SITL_TOTAL, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo RouteProgress(current = 7, completed = 6, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN an item past the total WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = SITL_TOTAL + 1, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN AUTO on the ground disarmed after no start, still active at item 1, WHEN following THEN no progress`() {
        val telemetry = missionCurrent(seq = 1, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(vehicle(armed = false), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an armed HEARTBEAT just under 1,5 s old WHEN following THEN is the progress`() {
        val vehicle = vehicle(armed = true)
        clock += HEARTBEAT_MAX_AGE - 1.milliseconds

        val result = rule.progressOf(vehicle, missionCurrent(seq = 2, total = SITL_TOTAL, active = true))

        result shouldBeEqualTo RouteProgress(current = 2, completed = 1, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN an armed HEARTBEAT exactly 1,5 s old WHEN following THEN is stale by that age`() {
        val vehicle = vehicle(armed = true)
        clock += HEARTBEAT_MAX_AGE

        val result = rule.progressOf(vehicle, missionCurrent(seq = 2, total = SITL_TOTAL, active = true))

        result?.staleFor shouldBeEqualTo HEARTBEAT_MAX_AGE
    }

    @Tag("REQ-026")
    @Test
    fun `GIVEN both too old WHEN following THEN the age is the older one`() {
        val telemetry = missionCurrent(seq = 2, total = SITL_TOTAL, active = true)
        clock += 1.seconds
        val vehicle = vehicle(armed = true)
        clock += 4.seconds

        val result = rule.progressOf(vehicle, telemetry)

        result?.staleFor shouldBeEqualTo 5.seconds
    }

    @Test
    fun `GIVEN no vehicle WHEN following THEN there is no progress`() {
        val telemetry = missionCurrent(seq = 2, total = SITL_TOTAL, active = true)

        val result = rule.progressOf(null, telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a replay at item 4 WHEN following THEN is the replay's progress`() {
        val telemetry = missionCurrent(seq = 4, total = SITL_TOTAL, active = true).copy(origin = DataOrigin.REPLAY)

        val result = rule.progressOf(armedNow(), telemetry)

        result shouldBeEqualTo RouteProgress(current = 4, completed = 3, total = RouteTotal.Known(SITL_TOTAL))
    }

    @Test
    fun `GIVEN telemetry without MISSION_CURRENT WHEN following THEN there is no progress`() {
        val telemetry = Telemetry(origin = DataOrigin.LIVE)

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN no telemetry at all WHEN following THEN there is no progress`() {
        val telemetry: Telemetry? = null

        val result = rule.progressOf(armedNow(), telemetry)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a maximum age of 0 WHEN building the rule THEN it is refused`() {
        val maxAge = Duration.ZERO

        val result = invoking { RouteProgressRule(maxAge) }

        result shouldThrow IllegalArgumentException::class
    }

    @Test
    fun `GIVEN a HEARTBEAT maximum age of 0 WHEN building the rule THEN it is refused`() {
        val heartbeatMaxAge = Duration.ZERO

        val result = invoking { RouteProgressRule(heartbeatMaxAge = heartbeatMaxAge) }

        result shouldThrow IllegalArgumentException::class
    }

    private fun armedNow() = vehicle(armed = true)

    private fun vehicle(armed: Boolean) = Vehicle(
        VehicleState(SystemId(1), VehicleType.COPTER, FlightMode.Named("Auto"), armed),
        VehicleLink.CONNECTED,
        clock.markNow(),
        DataOrigin.LIVE,
    )

    private fun missionCurrent(seq: Int, total: Int?, active: Boolean) = Telemetry(
        origin = DataOrigin.LIVE,
        missionCurrent = Timed(MissionCurrentItem(seq, total, active), clock.markNow()),
    )
}

/** The route flown in SITL for #155: take off, five waypoints and RTL, home excluded. */
private const val SITL_TOTAL = 7

private val MAX_AGE = 2.seconds

private val HEARTBEAT_MAX_AGE = 1.5.seconds
