package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.telemetry.MissionCurrentItem
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryKind
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.Vehicle
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The route's progress from MISSION_CURRENT (REQ-060), which the vehicle repeats, so a lost one changes nothing;
 * MISSION_ITEM_REACHED is never read, since a lost one is never sent again (#149). There is none unless the last
 * MISSION_CURRENT shows the mission active at an item from 1 up to its total and the last HEARTBEAT shows the vehicle
 * armed; it is stale once the first is [maxAge] old or the second [heartbeatMaxAge] old. ArduCopter reports a mission active in AUTO on the ground before any start,
 * and still after its disarm, so the mission's state alone is no sign the route runs. It says where the vehicle is in
 * its own mission, not that it flies nor that the mission is the local route; a replay gives the replay's progress.
 */
class RouteProgressRule(
    val maxAge: Duration = StalenessRule.DEFAULT_THRESHOLDS.getValue(TelemetryKind.MISSION_CURRENT),
    val heartbeatMaxAge: Duration = DEFAULT_HEARTBEAT_MAX_AGE,
) {

    init {
        require(maxAge > Duration.ZERO) { "MISSION_CURRENT's maximum age must be positive, was $maxAge" }
        require(heartbeatMaxAge > Duration.ZERO) {
            "The HEARTBEAT's maximum age must be positive, was $heartbeatMaxAge"
        }
    }

    fun progressOf(vehicle: Vehicle?, telemetry: Telemetry?): RouteProgress? {
        val timed = telemetry?.missionCurrent
        val armed = vehicle?.takeIf { it.state.armed }
        return if (timed == null || armed == null) null else progressOf(armed, timed)
    }

    private fun progressOf(armed: Vehicle, timed: Timed<MissionCurrentItem>): RouteProgress? {
        val item = timed.value
        val total = item.total
        val staleFor = listOfNotNull(
            timed.receivedAt.elapsedNow().takeIf { it >= maxAge },
            armed.lastHeartbeat.elapsedNow().takeIf { it >= heartbeatMaxAge },
        ).maxOrNull()
        val inRoute = item.seq >= FIRST_ITEM && (total == null || item.seq <= total)
        return RouteProgress(
            current = item.seq,
            completed = item.seq - FIRST_ITEM,
            total = total?.let { RouteTotal.Known(it) } ?: RouteTotal.Unknown,
            staleFor = staleFor,
        ).takeIf { item.active && inRoute }
    }

    companion object {
        /** As the start's gates judge a HEARTBEAT: one lost at 1 Hz still counts. */
        val DEFAULT_HEARTBEAT_MAX_AGE: Duration = 1.5.seconds

        /** Home is item 0, so a route's first item is 1. */
        private const val FIRST_ITEM = 1
    }
}
