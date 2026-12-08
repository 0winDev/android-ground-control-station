package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_LAND
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_RETURN_TO_LAUNCH
import com.owindev.gcs.data.vehicle.command.MAV_CMD_NAV_TAKEOFF

/**
 * [item] as a route holds it, the inverse of [missionPlanOf] for what ArduCopter reads of each command (ADR 0010);
 * [VehicleItem.Other] if no route can hold it.
 */
internal fun vehicleItemOf(item: MissionItemInt): VehicleItem {
    val isRelative = item.frame == MAV_FRAME_GLOBAL_RELATIVE_ALT && item.z.isFinite()
    val routeItem = when (item.command) {
        MAV_CMD_NAV_TAKEOFF -> RouteItem.TakeOff(item.z.toDouble()).takeIf { isRelative }

        MAV_CMD_NAV_WAYPOINT -> RouteItem.Waypoint(
            latitude = item.x / RouteItem.Waypoint.DEGREES_E7,
            longitude = item.y / RouteItem.Waypoint.DEGREES_E7,
            altitudeMetres = item.z.toDouble(),
            holdSeconds = item.param1.toDouble(),
        ).takeIf { isRelative && item.param1.isFinite() }

        // Its frame comes back as 0, whatever was sent: ArduPilot keeps no location for it (`stored_in_location`).
        MAV_CMD_NAV_RETURN_TO_LAUNCH -> RouteItem.ReturnToLaunch

        // With a position it flies there first (`ModeAuto::do_land`). Its altitude is never read but its frame is, by
        // the waypoint before it (`ModeAuto::set_next_wp`): a terrain one without terrain data ends the route there.
        MAV_CMD_NAV_LAND -> RouteItem.Land.takeIf { isRelative && item.x == 0 && item.y == 0 }

        else -> null
    }
    return routeItem?.let(VehicleItem::Known) ?: VehicleItem.Other
}
