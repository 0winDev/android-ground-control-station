package com.owindev.gcs.core.domain.route.readback

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteItem.Land
import com.owindev.gcs.core.domain.route.RouteItem.ReturnToLaunch
import com.owindev.gcs.core.domain.route.RouteItem.TakeOff
import com.owindev.gcs.core.domain.route.RouteItem.Waypoint
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.truncate

/**
 * Compares a route with the mission read from the vehicle (REQ-058), item by item and without home, as ArduCopter keeps
 * what it is sent: positions in degrees × 10⁷, altitudes cut to whole cm and holds to whole seconds. Altitudes may be
 * 1 cm apart. A mission not read whole on the current key is unknown, and an empty route never matches.
 */
class MissionComparator {

    fun compare(route: Route, read: MissionRead, currentKey: CommandKey?): MissionComparison {
        if (read !is MissionRead.Read || read.key != currentKey) return MissionComparison.Unknown
        val differences = differencesOf(route, read.mission)
        return if (differences.isEmpty()) MissionComparison.Matches else MissionComparison.Differs(differences)
    }

    private fun differencesOf(route: Route, mission: VehicleMission): List<MissionDifference> = buildList {
        if (route.items.isEmpty()) add(MissionDifference.EmptyRoute)
        when (mission) {
            is VehicleMission.TooLong -> add(MissionDifference.ItemCount(route.items.size, mission.count))

            is VehicleMission.Items -> {
                if (route.items.size != mission.items.size) {
                    add(MissionDifference.ItemCount(route.items.size, mission.items.size))
                }
                route.items.zip(mission.items).forEachIndexed { index, (sent, held) ->
                    addAll(differencesOf(index, sent, held))
                }
            }
        }
    }

    private fun differencesOf(index: Int, sent: RouteItem, held: VehicleItem): List<MissionDifference> {
        val item = (held as? VehicleItem.Known)?.item
        val kindDiffers = listOf(MissionDifference.Kind(index))
        return when (sent) {
            is TakeOff -> if (item is TakeOff) {
                listOfNotNull(altitudeDifference(index, sent.altitudeMetres, item.altitudeMetres))
            } else {
                kindDiffers
            }

            is Waypoint -> if (item is Waypoint) waypointDifferences(index, sent, item) else kindDiffers

            ReturnToLaunch, Land -> if (item == sent) emptyList() else kindDiffers
        }
    }

    private fun waypointDifferences(index: Int, sent: Waypoint, held: Waypoint): List<MissionDifference> =
        listOfNotNull(
            MissionDifference.Position(index).takeUnless { isSamePosition(sent, held) },
            altitudeDifference(index, sent.altitudeMetres, held.altitudeMetres),
            MissionDifference.Hold(index).takeUnless { isSameHold(sent.holdSeconds, held.holdSeconds) },
        )

    private fun altitudeDifference(index: Int, sent: Double, held: Double): MissionDifference? =
        MissionDifference.Altitude(index).takeUnless { isSameAltitude(sent, held) }

    // `Math.round` makes NaN 0, a real position.
    private fun isSamePosition(sent: Waypoint, held: Waypoint): Boolean = sent.latitude.isFinite() &&
        sent.longitude.isFinite() &&
        held.latitude.isFinite() &&
        held.longitude.isFinite() &&
        sent.latitudeE7 == held.latitudeE7 &&
        sent.longitudeE7 == held.longitudeE7

    /**
     * [sent] is cut in float32 as ArduPilot's `location.alt = packet.z * 100.0f` does (`AP_Mission.cpp`), so 2.1 m is
     * 209 cm; [held] is already whole cm, sent back as m. NaN and ±∞ fail the comparison.
     */
    private fun isSameAltitude(sent: Double, held: Double): Boolean {
        val sentCentimetres = truncate(sent.toFloat() * CENTIMETRES_PER_METRE).toDouble()
        val heldCentimetres = round(held * CENTIMETRES_PER_METRE)
        return abs(sentCentimetres - heldCentimetres) <= ALTITUDE_TOLERANCE_CENTIMETRES
    }

    /** [sent] is cut as ArduPilot's `(uint16_t)packet.param1`. A difference, not `==`: ∞ would equal itself. */
    private fun isSameHold(sent: Double, held: Double): Boolean = truncate(sent.toFloat()).toDouble() - held == 0.0

    private companion object {
        const val CENTIMETRES_PER_METRE = 100f
        const val ALTITUDE_TOLERANCE_CENTIMETRES = 1.0
    }
}
