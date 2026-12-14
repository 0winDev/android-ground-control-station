package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionComparison
import com.owindev.gcs.core.domain.route.readback.MissionDifference
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.ReadFailure
import com.owindev.gcs.core.domain.route.readback.UnknownReason
import com.owindev.gcs.core.domain.vehicle.command.CommandKey

/** What the vehicle held when [read], against [route] (REQ-058); a read on another key says nothing of it. */
internal fun MissionComparator.words(route: Route, read: MissionRead, currentKey: CommandKey?): Words =
    when (val comparison = compare(route, read, currentKey)) {
        MissionComparison.Matches -> Words(R.string.mission_read_matches)
        is MissionComparison.Differs -> comparison.differences.words(route)
        MissionComparison.Unknown -> ((read as? MissionRead.Unknown)?.reason ?: UnknownReason.NotRead).words()
    }

private fun UnknownReason.words(): Words = when (this) {
    UnknownReason.NotRead -> Words(R.string.mission_read_not_read)
    UnknownReason.Reading -> Words(R.string.mission_read_reading)
    UnknownReason.Uploading -> Words(R.string.mission_read_uploading)
    is UnknownReason.Failed -> Words(R.string.mission_read_failed, listOf(failure.words()))
}

private fun ReadFailure.words(): Words = when (this) {
    ReadFailure.NoAnswer -> Words(R.string.mission_read_no_answer)
    is ReadFailure.Refused -> result.words()
    ReadFailure.Changed -> Words(R.string.mission_read_changed)
    is ReadFailure.NotSent -> Words(reason.text())
}

/** The first difference and how many more; an empty vehicle is said as such, not as a count. */
private fun List<MissionDifference>.words(route: Route): Words {
    val first = first()
    return when {
        first is MissionDifference.ItemCount && first.vehicle == 0 -> Words(R.string.mission_read_none)
        size == 1 -> Words(R.string.mission_read_differs, listOf(first.words(route)))
        else -> Words(R.string.mission_read_differs_more, listOf(first.words(route), size - 1))
    }
}

private fun MissionDifference.words(route: Route): Words = when (this) {
    MissionDifference.EmptyRoute -> Words(R.string.mission_violation_empty)
    is MissionDifference.ItemCount -> Words(R.string.mission_difference_count, listOf(vehicle, this.route))
    is MissionDifference.Kind -> Words(R.string.mission_difference_kind, listOf(route.nameOf(item)))
    is MissionDifference.Position -> Words(R.string.mission_difference_position, listOf(route.nameOf(item)))
    is MissionDifference.Altitude -> Words(R.string.mission_difference_altitude, listOf(route.nameOf(item)))
    is MissionDifference.Hold -> Words(R.string.mission_difference_hold, listOf(route.nameOf(item)))
}

/** As the list names it: a waypoint by its number there, not by the vehicle's. */
private fun Route.nameOf(item: Int): Words = when (items[item]) {
    is RouteItem.TakeOff -> Words(R.string.mission_item_take_off)
    is RouteItem.Waypoint -> Words(R.string.mission_item_waypoint_number, listOf(waypointNumber(item)))
    RouteItem.ReturnToLaunch -> Words(R.string.mission_end_rtl)
    RouteItem.Land -> Words(R.string.mission_end_land)
}
