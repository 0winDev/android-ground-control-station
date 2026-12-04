package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_LAND
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_RETURN_TO_LAUNCH
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_TAKEOFF
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1

/** `MAV_FRAME_GLOBAL_RELATIVE_ALT` (`common.xml`): altitude above home, which replaced the `_INT` frame (6). */
internal const val MAV_FRAME_GLOBAL_RELATIVE_ALT = 3

/** "NaN to use the current system yaw heading mode" (`common.xml`), as QGroundControl 5.0.8 sends it (#148). */
private const val DEFAULT_YAW = Float.NaN

private const val NO_POSITION = 0

/**
 * The plan uploading [route] to [target]'s autopilot, home's placeholder first at [home], the home the route was judged
 * on; `null` if the items break the protocol's rules. Items go as QGroundControl 5.0.8 sent them (#148), positions in
 * degrees × 10⁷ exactly as [RouteItem.Waypoint.latitudeE7] judged them.
 */
internal fun missionPlanOf(route: Route, home: Home, target: SystemId): MissionUploadPlan? {
    val homeX = degreesE7(home.latitude)
    val homeY = degreesE7(home.longitude)
    val placeholder = item(target, seq = 0, MAV_CMD_NAV_WAYPOINT, frame = MAV_FRAME_GLOBAL)
        .copy(current = 1, x = homeX, y = homeY, z = home.altitudeMsl.toFloat())
    val items = route.items.mapIndexed { index, routeItem ->
        val seq = index + 1
        when (routeItem) {
            // ArduCopter takes off where it stands (`ModeAuto::takeoff_start`): home's position, as QGroundControl.
            is RouteItem.TakeOff -> item(target, seq, MAV_CMD_NAV_TAKEOFF)
                .copy(param4 = DEFAULT_YAW, x = homeX, y = homeY, z = routeItem.altitudeMetres.toFloat())

            is RouteItem.Waypoint -> item(target, seq, MAV_CMD_NAV_WAYPOINT).copy(
                param1 = routeItem.holdSeconds.toFloat(),
                param4 = DEFAULT_YAW,
                x = Math.toIntExact(routeItem.latitudeE7),
                y = Math.toIntExact(routeItem.longitudeE7),
                z = routeItem.altitudeMetres.toFloat(),
            )

            // `ModeAuto::do_RTL` reads nothing of the item.
            RouteItem.ReturnToLaunch -> item(target, seq, MAV_CMD_NAV_RETURN_TO_LAUNCH)

            // Latitude and longitude 0 land where the vehicle is (`ModeAuto::do_land`).
            RouteItem.Land -> item(target, seq, MAV_CMD_NAV_LAND).copy(param4 = DEFAULT_YAW)
        }
    }
    return MissionUploadPlan.of(listOf(placeholder) + items)
}

/** Rounded as [RouteItem.Waypoint.latitudeE7] is, ties toward +∞, so home goes where its HOME_POSITION put it. */
private fun degreesE7(degrees: Double): Int = Math.toIntExact(Math.round(degrees * RouteItem.Waypoint.DEGREES_E7))

private fun item(target: SystemId, seq: Int, command: Int, frame: Int = MAV_FRAME_GLOBAL_RELATIVE_ALT) = MissionItemInt(
    targetSystem = target.value,
    targetComponent = MAV_COMP_ID_AUTOPILOT1,
    seq = seq,
    frame = frame,
    command = command,
    current = 0,
    autocontinue = 1,
    param1 = 0f,
    param2 = 0f,
    param3 = 0f,
    param4 = 0f,
    x = NO_POSITION,
    y = NO_POSITION,
    z = 0f,
    missionType = MAV_MISSION_TYPE_MISSION,
)
