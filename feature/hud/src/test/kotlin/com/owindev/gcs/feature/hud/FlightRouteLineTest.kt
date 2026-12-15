package com.owindev.gcs.feature.hud

import com.owindev.gcs.core.domain.route.FlightRouteStatus
import com.owindev.gcs.core.domain.route.RouteProgress
import com.owindev.gcs.core.domain.route.RouteTotal
import com.owindev.gcs.core.domain.route.readback.MissionDifference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-060")
class FlightRouteLineTest {

    @Test
    fun `GIVEN a stale progress WHEN mapping it THEN its age is shown in whole seconds, never 0`() {
        val status = FlightRouteStatus.Matches(RouteProgress(2, 1, RouteTotal.Known(5), staleFor = 500.milliseconds))

        val result = status.toLine()

        result shouldBeEqualTo FlightRouteLine.Progress(current = 2, total = 5, staleFor = 1.seconds, replay = false)
    }

    @Test
    fun `GIVEN a progress with no total WHEN mapping it THEN the total is none`() {
        val status = FlightRouteStatus.Replayed(RouteProgress(2, 1, RouteTotal.Unknown))

        val result = status.toLine()

        result shouldBeEqualTo FlightRouteLine.Progress(current = 2, total = null, staleFor = null, replay = true)
    }

    @Test
    fun `GIVEN a difference WHEN mapping it THEN the route is held`() {
        val status = FlightRouteStatus.Differs(
            listOf(MissionDifference.EmptyRoute),
        )

        val result = status.toLine()

        result shouldBeEqualTo FlightRouteLine.Differs
    }
}
