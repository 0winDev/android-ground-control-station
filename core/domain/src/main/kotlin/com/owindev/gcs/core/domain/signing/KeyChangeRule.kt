package com.owindev.gcs.core.domain.signing

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.Vehicle

/**
 * Whether the operator may make, change or remove the link's key now (REQ-067, ADR 0012): never while a live vehicle
 * is armed, as it was last heard, lost or not, nor while a mission transfer or a command that may arm it is in flight.
 * The app can tell only while every live vehicle is heard; a replay's vehicles never count.
 */
class KeyChangeRule(private val linkLossRule: LinkLossRule) {

    fun verdictOf(vehicles: Collection<Vehicle>, hold: KeyChangeHold?): KeyChangeVerdict {
        val live = vehicles.filter { it.origin == DataOrigin.LIVE }
        return when {
            live.any { it.state.armed } -> KeyChangeVerdict.VEHICLE_ARMED
            hold == KeyChangeHold.TRANSFER -> KeyChangeVerdict.TRANSFER_RUNNING
            hold == KeyChangeHold.COMMAND -> KeyChangeVerdict.COMMAND_RUNNING
            live.isEmpty() || live.any(linkLossRule::isLost) -> KeyChangeVerdict.CANNOT_TELL
            else -> KeyChangeVerdict.ALLOWED
        }
    }
}

enum class KeyChangeVerdict {

    ALLOWED,

    VEHICLE_ARMED,

    /** A mission transfer runs ([KeyChangeHold.TRANSFER]): what is left of it would go out on another key. */
    TRANSFER_RUNNING,

    /** A command in flight may still arm the vehicle ([KeyChangeHold.COMMAND]), which then ignores another key. */
    COMMAND_RUNNING,

    /**
     * No live vehicle is heard, or one is lost: an armed one may be out of reach. The operator must confirm that the
     * vehicle is on the ground.
     */
    CANNOT_TELL,
}
