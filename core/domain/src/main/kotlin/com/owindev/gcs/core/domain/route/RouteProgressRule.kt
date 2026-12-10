package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryKind
import kotlin.time.Duration

/**
 * The route's progress from MISSION_CURRENT alone (REQ-060), which the vehicle repeats, so a lost one changes nothing;
 * MISSION_ITEM_REACHED is never read, since a lost one is never sent again (#149). There is none unless a
 * MISSION_CURRENT younger than [maxAge] shows the mission running at an item from 1 up to its total: no item (0), a
 * mission stopped, finished or out of AUTO, or one stale, gives `null`, never an old item shown as current.
 */
class RouteProgressRule(
    val maxAge: Duration = StalenessRule.DEFAULT_THRESHOLDS.getValue(TelemetryKind.MISSION_CURRENT),
) {

    init {
        require(maxAge > Duration.ZERO) { "MISSION_CURRENT's maximum age must be positive, was $maxAge" }
    }

    fun progressOf(telemetry: Telemetry?): RouteProgress? {
        val timed = telemetry?.missionCurrent ?: return null
        val item = timed.value
        val total = item.total
        val fresh = timed.receivedAt.elapsedNow() < maxAge
        val inRoute = item.seq >= FIRST_ITEM && (total == null || item.seq <= total)
        return RouteProgress(
            current = item.seq,
            completed = item.seq - FIRST_ITEM,
            total = total?.let { RouteTotal.Known(it) } ?: RouteTotal.Unknown,
        ).takeIf { fresh && item.running && inRoute }
    }

    private companion object {
        /** Home is item 0, so a route's first item is 1. */
        const val FIRST_ITEM = 1
    }
}
