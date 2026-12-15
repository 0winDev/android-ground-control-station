package com.owindev.gcs.core.domain.route

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionComparison
import com.owindev.gcs.core.domain.route.readback.MissionDifference
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.command.CommandKey

/** What the flight screen can say of the route against the active vehicle (REQ-058, REQ-060). */
sealed interface FlightRouteStatus {

    /** Nothing to say: no route, no vehicle heard live, or none on the current key. */
    data object Unjudged : FlightRouteStatus

    /** The vehicle's mission is not known on the current key; [failed] when its last download did not finish. */
    data class NotRead(val failed: Boolean) : FlightRouteStatus

    /** Every difference found between the route and the mission read, never empty. */
    data class Differs(val differences: List<MissionDifference>) : FlightRouteStatus

    /** The mission read is the route; [progress] only while the vehicle holds it and flies it. */
    data class Matches(val progress: RouteProgress?) : FlightRouteStatus

    /** A replay: its own progress, never compared with the local route, which it did not fly. */
    data class Replayed(val progress: RouteProgress?) : FlightRouteStatus
}

/** Judges the route against the active vehicle's mission read and its MISSION_CURRENT (REQ-058, REQ-060). */
class FlightRouteJudge(
    private val comparator: MissionComparator,
    private val rule: RouteProgressRule,
    private val linkLoss: LinkLossRule,
) {

    /**
     * Nothing is judged for a vehicle whose link is lost. The progress is only the vehicle's own: a MISSION_CURRENT
     * from before the read says nothing of the mission read, and a total other than the route's means another GCS
     * replaced the mission since.
     */
    fun judge(
        route: Route?,
        vehicle: Vehicle?,
        telemetry: Telemetry?,
        read: MissionRead,
        key: CommandKey?,
    ): FlightRouteStatus {
        val heard = vehicle?.takeUnless(linkLoss::isLost)
        val own = heard?.let { telemetry?.takeIf { kept -> kept.origin == it.origin } }
        return when {
            heard == null -> FlightRouteStatus.Unjudged

            heard.origin == DataOrigin.REPLAY -> FlightRouteStatus.Replayed(rule.progressOf(heard, own))

            route == null -> FlightRouteStatus.Unjudged

            else -> when (val comparison = comparator.compare(route, read, key)) {
                MissionComparison.Unknown -> FlightRouteStatus.NotRead(failed = read.hasFailed())

                is MissionComparison.Differs -> FlightRouteStatus.Differs(comparison.differences)

                MissionComparison.Matches -> FlightRouteStatus.Matches(
                    rule.progressOf(heard, own?.since(read))?.takeIf {
                        it.total == RouteTotal.Unknown || it.total == RouteTotal.Known(route.items.size)
                    },
                )
            }
        }
    }
}

private fun MissionRead.hasFailed(): Boolean = this is MissionRead.Unknown && reason is UnknownReason.Failed

private fun Telemetry.since(read: MissionRead): Telemetry = copy(
    missionCurrent = missionCurrent?.takeIf {
        // The later of the two marks has the smaller age: read it first.
        read is MissionRead.Read && it.receivedAt.elapsedNow() <= read.startedAt.elapsedNow()
    },
)
