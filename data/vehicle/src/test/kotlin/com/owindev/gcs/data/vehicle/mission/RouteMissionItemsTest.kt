package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Expected items follow QGroundControl 5.0.8's upload in `mission/session.tsv` (#148). */
@Tag("REQ-057")
class RouteMissionItemsTest {

    private val target = SystemId(TARGET_SYSTEM)

    @Test
    fun `GIVEN a route WHEN planned THEN home's placeholder leads at home and each item goes as QGroundControl's`() {
        val route = Route(
            listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(-35.3623715, 149.1639215, altitudeMetres = 20.0, holdSeconds = 5.0),
                RouteItem.ReturnToLaunch,
            ),
        )

        val result = missionPlanOf(route, HOME, target)?.items

        result shouldBeEqualTo listOf(
            item(seq = 0, frame = 0, command = 16).copy(current = 1, x = HOME_X, y = HOME_Y, z = 585.0f),
            item(seq = 1, frame = 3, command = 22).copy(param4 = Float.NaN, x = HOME_X, y = HOME_Y, z = 10.0f),
            item(seq = 2, frame = 3, command = 16)
                .copy(param1 = 5.0f, param4 = Float.NaN, x = -353_623_715, y = 1_491_639_215, z = 20.0f),
            item(seq = 3, frame = 3, command = 20),
        )
    }

    @Test
    fun `GIVEN a route ending with a land WHEN planned THEN it lands where the vehicle is`() {
        val route = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), RouteItem.Land))

        val result = missionPlanOf(route, HOME, target)?.items?.last()

        result shouldBeEqualTo item(seq = 2, frame = 3, command = 21).copy(param4 = Float.NaN)
    }

    @Test
    fun `GIVEN positions at a half in degrees E7 WHEN planned THEN they round toward +inf as judged`() {
        val waypoint = RouteItem.Waypoint(
            latitude = 35.16015625,
            longitude = 149.16015625,
            altitudeMetres = 20.0,
            holdSeconds = 0.0,
        )
        val route = Route(listOf(RouteItem.TakeOff(altitudeMetres = 10.0), waypoint, RouteItem.ReturnToLaunch))

        val result = missionPlanOf(route, HOME, target)?.items?.get(2)?.let { it.x to it.y }

        result shouldBeEqualTo (351_601_563 to 1_491_601_563)
    }

    @Test
    fun `GIVEN an empty route WHEN planned THEN there is no plan`() {
        val route = Route(emptyList())

        val result = missionPlanOf(route, HOME, target)

        result.shouldBeNull()
    }

    private companion object {
        const val TARGET_SYSTEM = 1
        const val HOME_X = -353_633_515
        const val HOME_Y = 1_491_652_412
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
    }
}

private fun item(seq: Int, frame: Int, command: Int) = MissionItemInt(
    targetSystem = 1,
    targetComponent = 1,
    seq = seq,
    frame = frame,
    command = command,
    current = 0,
    autocontinue = 1,
    param1 = 0f,
    param2 = 0f,
    param3 = 0f,
    param4 = 0f,
    x = 0,
    y = 0,
    z = 0f,
    missionType = 0,
)
