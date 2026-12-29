package com.owindev.gcs.data.cot

import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.telemetry.GlobalPosition
import com.owindev.gcs.core.domain.telemetry.GpsFixType
import com.owindev.gcs.core.domain.telemetry.GpsStatus
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReading
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.Vehicle
import com.owindev.gcs.core.domain.vehicle.VehicleLink
import com.owindev.gcs.core.domain.vehicle.VehicleState
import com.owindev.gcs.core.domain.vehicle.VehicleType
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.RouteAddress
import com.owindev.gcs.core.domain.vehicle.command.VehicleRoute
import java.util.UUID
import kotlin.time.TimeMark

internal val INSTALLATION: UUID = UUID.fromString("3f1c9a52-7d0e-4b7e-9a44-5b1f0c2d6e88")

/** `cot/flying.xml`'s vehicle. */
internal val FLYING = GlobalPosition(
    latitude = 40.4168,
    longitude = -3.7038,
    altitudeMsl = 700.12,
    altitudeAboveHome = 20.0,
    velocityNorth = 3.0,
    velocityEast = 4.0,
    velocityDown = -12.0,
    heading = null,
)

internal const val ELLIPSOID_ABOVE_MSL = 51.5

/** A live vehicle that may be sent, all of it received at [at]. */
internal fun readingAt(
    at: TimeMark,
    position: GlobalPosition = FLYING,
    fixType: GpsFixType = GpsFixType.Fix3d,
    link: VehicleLink = VehicleLink.CONNECTED,
    route: VehicleRoute = routeOn(RouteAddress("192.168.1.30", 14550)),
) = ActiveVehicleReading(
    vehicle = Vehicle(
        state = VehicleState(SystemId(1), VehicleType.COPTER, FlightMode.Named("GUIDED"), armed = true),
        link = link,
        lastHeartbeat = at,
        origin = DataOrigin.LIVE,
    ),
    telemetry = Telemetry(
        origin = DataOrigin.LIVE,
        position = Timed(position, at),
        gps = Timed(gps(fixType), at),
    ),
    route = route,
)

internal fun routeOn(pinned: RouteAddress) =
    VehicleRoute(key = CommandKey(SystemId(1), connection = 1), pinned = pinned, heard = emptyMap())

private fun gps(fixType: GpsFixType) = GpsStatus(
    fixType = fixType,
    satellitesVisible = 10,
    hdop = 1.21,
    vdop = 2.0,
    groundSpeed = 5.0,
    courseOverGround = 53.1,
    horizontalAccuracy = 0.3,
    verticalAccuracy = 0.3,
    yaw = null,
    ellipsoidAboveMsl = ELLIPSOID_ABOVE_MSL,
)
