package com.owindev.gcs.data.vehicle.di

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteValidator
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.data.vehicle.replay.PipelineClock
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * The validator Hilt provides judges on the pipeline's clock, the one the listener marks home's arrival on
 * (`DefaultVehicleRepository`), so a verdict's `judgedAt` and home's mark compare: marks of two sources throw.
 */
@Tag("REQ-055")
@Tag("REQ-057")
class RouteClockWiringTest {

    private val device = TestTimeSource()
    private val pipeline = PipelineClock(device = device)

    private lateinit var validator: RouteValidator

    @BeforeEach
    fun setUp() {
        validator = VehicleDataModule.provideRouteValidator(pipeline)
    }

    @Test
    fun `GIVEN a home marked on the pipeline's clock 1 s ago WHEN judged THEN the verdict is 1 s after the home`() {
        val home = Timed(HOME, pipeline.markNow())
        device += 1.seconds
        val telemetry = mapOf(SYSTEM to Telemetry(DataOrigin.LIVE, home = home))

        val result = validator.judge(ROUTE, SYSTEM, telemetry) as RouteVerdict.Valid

        result.judgedAt - (result.home.receivedAt as ComparableTimeMark) shouldBeEqualTo 1.seconds
    }

    private companion object {
        val SYSTEM = SystemId(1)
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
        val ROUTE = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), RouteItem.Land))
    }
}
