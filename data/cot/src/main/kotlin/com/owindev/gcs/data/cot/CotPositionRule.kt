package com.owindev.gcs.data.cot

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.GlobalPosition
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.telemetry.TelemetryKind
import com.owindev.gcs.core.domain.telemetry.isPositionVerified
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.domain.vehicle.SystemId
import kotlin.time.Duration

/** A position that may leave the device, with the [age] it was judged at. */
internal data class SendablePosition(
    val systemId: SystemId,
    val position: GlobalPosition,
    val age: Duration,
    val ellipsoidAboveMsl: Double?,
)

/**
 * Which position may be sent (REQ-070): the live vehicle's, CONNECTED, fresh (REQ-026) and verified (REQ-029), all
 * judged now, on the clock that marked it.
 */
internal class CotPositionRule(private val linkLoss: LinkLossRule, private val staleness: StalenessRule) {

    fun sendable(reading: ActiveVehicleReading): SendablePosition? {
        val (vehicle, telemetry) = reading
        val position = telemetry.position ?: return null
        // Read once: the age judged is the age sent.
        val age = position.receivedAt.elapsedNow()
        val live = vehicle.origin == DataOrigin.LIVE && telemetry.origin == DataOrigin.LIVE
        val current = !linkLoss.isLost(vehicle) && !staleness.isStale(TelemetryKind.POSITION, age)
        return if (live && current && telemetry.isPositionVerified(staleness)) {
            SendablePosition(vehicle.state.systemId, position.value, age, telemetry.gps?.value?.ellipsoidAboveMsl)
        } else {
            null
        }
    }
}
