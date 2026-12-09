package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.mavlink.MavlinkMessage
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionAck
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionCount
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequest
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionRequestInt
import com.owindev.gcs.data.vehicle.command.CommandRoute
import com.owindev.gcs.data.vehicle.command.CommandRoutes
import com.owindev.gcs.data.vehicle.command.MAV_COMP_ID_AUTOPILOT1
import com.owindev.gcs.data.vehicle.link.GcsMessageSender
import com.owindev.gcs.data.vehicle.link.ReceivedMessage
import com.owindev.gcs.data.vehicle.link.SessionId
import java.net.InetSocketAddress

/** These routes to [systemId], open only to the [address] a transfer started on: answers come only from there. */
internal fun CommandRoutes.pinnedTo(systemId: SystemId, address: InetSocketAddress): CommandRoute =
    when (val route = routeTo(systemId)) {
        is CommandRoute.Open -> if (route.address == address) route else CommandRoute.Closed(NotSentReason.RouteChanged)
        is CommandRoute.Closed -> route
    }

/**
 * Only a transfer's own exchange: [systemId]'s autopilot, by the [address] the transfer started on while [routes]
 * keep it, in the [current] session, addressed to this GCS. Another GCS's messages on a shared link never count.
 */
internal fun ReceivedMessage.isTransferOf(
    systemId: SystemId,
    address: InetSocketAddress,
    current: SessionId,
    routes: CommandRoutes,
): Boolean {
    val target = message.missionTarget ?: return false
    return session == current &&
        this.systemId == systemId.value &&
        componentId == MAV_COMP_ID_AUTOPILOT1 &&
        sender == address &&
        target == THIS_GCS &&
        (routes.pinnedTo(systemId, address) as? CommandRoute.Closed)?.reason != NotSentReason.RouteChanged
}

/** Who a mission message a vehicle sends is for, or `null` for any other message. */
private val MavlinkMessage.missionTarget: Pair<Int, Int>?
    get() = when (this) {
        is MissionRequest -> targetSystem to targetComponent
        is MissionRequestInt -> targetSystem to targetComponent
        is MissionAck -> targetSystem to targetComponent
        is MissionCount -> targetSystem to targetComponent
        is MissionItemInt -> targetSystem to targetComponent
        else -> null
    }

private val THIS_GCS = GcsMessageSender.GCS_SYSTEM_ID to GcsMessageSender.GCS_COMPONENT_ID
