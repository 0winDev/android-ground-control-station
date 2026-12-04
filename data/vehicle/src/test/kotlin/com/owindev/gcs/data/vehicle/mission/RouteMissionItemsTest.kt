package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import java.net.InetAddress
import java.net.InetSocketAddress
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Expected items follow QGroundControl 5.0.8's upload in `mission/session.tsv` (#148). */
@Tag("REQ-057")
class RouteMissionItemsTest {

    @Test
    fun `GIVEN a route WHEN planned THEN home's placeholder leads at home and each item goes as QGroundControl's`() {
        val route = Route(
            listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(-35.3623715, 149.1639215, altitudeMetres = 20.0, holdSeconds = 5.0),
                RouteItem.ReturnToLaunch,
            ),
        )

        val result = missionPlanOf(uploadOf(route))?.items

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

        val result = missionPlanOf(uploadOf(route))?.items?.last()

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

        val result = missionPlanOf(uploadOf(route))?.items?.get(2)?.let { it.x to it.y }

        result shouldBeEqualTo (351_601_563 to 1_491_601_563)
    }

    @Test
    fun `GIVEN an upload confirmed for system 2 WHEN planned THEN every item targets system 2's autopilot`() {
        val upload = uploadOf(routeThrough(-35.0, 149.0)).copy(key = CommandKey(SystemId(2), connection = 7))

        val result = missionPlanOf(upload)?.items?.map { it.targetSystem to it.targetComponent }?.distinct()

        result shouldBeEqualTo listOf(2 to 1)
    }

    @Test
    fun `GIVEN an empty route WHEN planned THEN there is no plan`() {
        val route = Route(emptyList())

        val result = missionPlanOf(uploadOf(route))

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN a waypoint not a number, infinite or far off the globe WHEN planned THEN no plan and no throw`() {
        val latitudes = listOf(Double.NaN, Double.POSITIVE_INFINITY, 1e300)

        val result = latitudes.map { latitude -> missionPlanOf(uploadOf(routeThrough(latitude, 149.0))) }

        result shouldBeEqualTo listOf(null, null, null)
    }

    @Test
    fun `GIVEN waypoints at the globe's edges WHEN planned THEN they fit in degrees E7`() {
        val edges = listOf(90.0 to 180.0, -90.0 to -180.0)

        val result = edges.map { (latitude, longitude) ->
            missionPlanOf(uploadOf(routeThrough(latitude, longitude)))?.items?.get(2)?.let { it.x to it.y }
        }

        result shouldBeEqualTo listOf(900_000_000 to 1_800_000_000, -900_000_000 to -1_800_000_000)
    }

    @Test
    fun `GIVEN a home not a number WHEN planned THEN no plan`() {
        val upload = uploadOf(routeThrough(-35.0, 149.0)).copy(home = HOME.copy(latitude = Double.NaN))

        val result = missionPlanOf(upload)

        result.shouldBeNull()
    }

    @Test
    fun `GIVEN an altitude or a hold not finite WHEN planned THEN no plan`() {
        val waypoint = RouteItem.Waypoint(-35.0, 149.0, altitudeMetres = 20.0, holdSeconds = 0.0)
        val routes = listOf(
            Route(listOf(RouteItem.TakeOff(Double.NaN), RouteItem.Land)),
            Route(
                listOf(
                    RouteItem.TakeOff(10.0),
                    waypoint.copy(altitudeMetres = Double.NEGATIVE_INFINITY),
                    RouteItem.Land,
                ),
            ),
            Route(listOf(RouteItem.TakeOff(10.0), waypoint.copy(holdSeconds = Double.NaN), RouteItem.Land)),
        )

        val result = routes.map { missionPlanOf(uploadOf(it)) }

        result shouldBeEqualTo listOf(null, null, null)
    }

    private fun uploadOf(route: Route) =
        GatedUpload(CommandKey(SystemId(TARGET_SYSTEM), connection = 7), route, HOME, ADDRESS)

    private companion object {
        const val TARGET_SYSTEM = 1
        const val HOME_X = -353_633_515
        const val HOME_Y = 1_491_652_412
        val HOME = Home(latitude = -35.3633515, longitude = 149.1652412, altitudeMsl = 585.0)
        val ADDRESS = InetSocketAddress(InetAddress.getLoopbackAddress(), 14_555)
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

private fun routeThrough(latitude: Double, longitude: Double) = Route(
    listOf(
        RouteItem.TakeOff(altitudeMetres = 10.0),
        RouteItem.Waypoint(latitude, longitude, altitudeMetres = 20.0, holdSeconds = 0.0),
        RouteItem.Land,
    ),
)
