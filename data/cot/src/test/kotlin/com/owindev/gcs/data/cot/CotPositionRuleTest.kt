package com.owindev.gcs.data.cot

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.GpsFixType
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-070")
class CotPositionRuleTest {

    private val timeSource = TestTimeSource()
    private val reading = readingAt(timeSource.markNow())

    private lateinit var rule: CotPositionRule

    @BeforeEach
    fun setUp() {
        rule = CotPositionRule(LinkLossRule(), StalenessRule())
    }

    @Test
    fun `GIVEN a position 999 ms old WHEN judging it THEN may be sent, with its age`() {
        timeSource += 999.milliseconds

        val result = rule.sendable(reading)

        result shouldBeEqualTo SendablePosition(SystemId(1), FLYING, 999.milliseconds, ELLIPSOID_ABOVE_MSL)
    }

    @Test
    fun `GIVEN a position 1 s old WHEN judging it THEN may not be sent`() {
        timeSource += 1.seconds

        val result = rule.sendable(reading)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN no position yet WHEN judging it THEN may not be sent`() {
        val unknown = reading.copy(telemetry = reading.telemetry.copy(position = null))

        val result = rule.sendable(unknown)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a fresh position of a vehicle the watchdog lost WHEN judging it THEN may not be sent`() {
        val lost = readingAt(timeSource.markNow(), link = VehicleLink.LOST)

        val result = rule.sendable(lost)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a HEARTBEAT 3 s old the watchdog has not judged WHEN judging a fresh position THEN may not be sent`() {
        timeSource += 3.seconds
        val silent = reading.copy(telemetry = readingAt(timeSource.markNow()).telemetry)

        val result = rule.sendable(silent)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a GPS without a 3D fix WHEN judging a fresh position THEN may not be sent`() {
        val noFix = readingAt(timeSource.markNow(), fixType = GpsFixType.Fix2d)

        val result = rule.sendable(noFix)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a position at exactly 0, 0 WHEN judging it THEN may not be sent`() {
        val unset = readingAt(timeSource.markNow(), position = FLYING.copy(latitude = 0.0, longitude = 0.0))

        val result = rule.sendable(unset)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a GPS report 2 s old WHEN judging a fresh position THEN may not be sent`() {
        timeSource += 2.seconds
        val fresh = readingAt(timeSource.markNow())
        val oldGps = fresh.copy(telemetry = fresh.telemetry.copy(gps = reading.telemetry.gps))

        val result = rule.sendable(oldGps)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a replayed vehicle WHEN judging it THEN may not be sent`() {
        val replayed = reading.copy(vehicle = reading.vehicle.copy(origin = DataOrigin.REPLAY))

        val result = rule.sendable(replayed)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN replayed telemetry WHEN judging it THEN may not be sent`() {
        val replayed = reading.copy(telemetry = reading.telemetry.copy(origin = DataOrigin.REPLAY))

        val result = rule.sendable(replayed)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a GPS that gives no ellipsoid height WHEN judging the position THEN is sent without it`() {
        val gps = checkNotNull(reading.telemetry.gps)
        val noHeight = reading.copy(
            telemetry = reading.telemetry.copy(gps = Timed(gps.value.copy(ellipsoidAboveMsl = null), gps.receivedAt)),
        )

        val result = rule.sendable(noHeight)

        result shouldBeEqualTo SendablePosition(SystemId(1), FLYING, 0.seconds, ellipsoidAboveMsl = null)
    }
}
