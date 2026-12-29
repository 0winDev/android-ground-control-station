package com.owindev.gcs.data.vehicle.state

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReader
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import com.owindev.gcs.data.vehicle.link.LinkSession
import com.owindev.gcs.data.vehicle.telemetry.TelemetryStore
import javax.inject.Inject

/**
 * It only reads current values and subscribes to nothing, so it never holds the link open. The session is read before
 * and after them: a replay, or a key that becomes active, may start in between.
 */
internal class LiveActiveVehicleReader @Inject constructor(
    private val session: LinkSession,
    private val vehicleRepository: VehicleRepository,
    private val store: TelemetryStore,
    private val routes: CommandRouteRepository,
) : ActiveVehicleReader {

    override fun read(): ActiveVehicleReading? {
        val current = session.session.value
        if (current.origin != DataOrigin.LIVE || store.session != current) return null
        val systemId = vehicleRepository.activeSystemId.value
        val vehicle = vehicleRepository.vehicles.value[systemId]
        val telemetry = store.telemetry.value[systemId]
        val route = routes.route.value?.takeIf { it.key.systemId == systemId }
        return if (vehicle == null || telemetry == null || route == null) {
            null
        } else {
            ActiveVehicleReading(vehicle, telemetry, route).takeIf { session.session.value == current }
        }
    }
}
