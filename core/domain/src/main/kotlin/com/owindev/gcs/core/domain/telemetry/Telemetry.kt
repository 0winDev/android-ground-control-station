package com.owindev.gcs.core.domain.telemetry

import com.owindev.gcs.core.domain.link.DataOrigin

/**
 * The last telemetry received from one vehicle, each part with the time it arrived (REQ-026). A part is
 * `null` until its first message arrives; a part that stops arriving keeps its last value and grows stale.
 *
 * Units are SI except angles, which are in degrees: latitude, longitude, headings, courses and attitude.
 * A field that the vehicle reported as unknown, or sent outside its documented range (REQ-031), is `null`,
 * never 0 nor a clamped or wrapped value. [origin] says whether it came from the live link or a replay.
 */
data class Telemetry(
    val origin: DataOrigin,
    val position: Timed<GlobalPosition>? = null,
    val attitude: Timed<Attitude>? = null,
    val airData: Timed<AirData>? = null,
    val battery: Timed<Battery>? = null,
    val gps: Timed<GpsStatus>? = null,
    val home: Timed<Home>? = null,
    val landed: Timed<LandedState>? = null,
    val preArm: Timed<PreArmStatus>? = null,
    val missionCurrent: Timed<MissionCurrentItem>? = null,
) {

    /** The part of [kind], to judge its age with [StalenessRule]; `null` until its first message. [home] has none. */
    operator fun get(kind: TelemetryKind): Timed<*>? = when (kind) {
        TelemetryKind.POSITION -> position
        TelemetryKind.ATTITUDE -> attitude
        TelemetryKind.AIR_DATA -> airData
        TelemetryKind.BATTERY -> battery
        TelemetryKind.GPS -> gps
        TelemetryKind.LANDED -> landed
        TelemetryKind.MISSION_CURRENT -> missionCurrent
    }
}

/**
 * The vehicle's estimated position and velocity, fused from GPS and its other sensors.
 *
 * @property latitude in degrees, WGS84.
 * @property longitude in degrees, WGS84.
 * @property altitudeMsl above mean sea level, in m.
 * @property altitudeAboveHome above the home position, in m: not above the ground under the vehicle.
 * @property velocityNorth in m/s.
 * @property velocityEast in m/s.
 * @property velocityDown in m/s: negative while climbing.
 * @property heading where the vehicle points, 0 (north) up to 360 degrees, or `null` if unknown or sent past
 *   359.99 degrees.
 */
data class GlobalPosition(
    val latitude: Double,
    val longitude: Double,
    val altitudeMsl: Double,
    val altitudeAboveHome: Double,
    val velocityNorth: Double,
    val velocityEast: Double,
    val velocityDown: Double,
    val heading: Double?,
)

/**
 * Where the vehicle returns to and measures its altitude above home from, as the vehicle reports it. It is never shown
 * as stale, since the vehicle sends none until it has one; only a route judges its age (REQ-055).
 *
 * @property latitude in degrees, WGS84.
 * @property longitude in degrees, WGS84.
 * @property altitudeMsl above mean sea level, in m.
 */
data class Home(val latitude: Double, val longitude: Double, val altitudeMsl: Double)

/**
 * The vehicle's attitude, each angle in degrees from -180 to 180 as the vehicle sends it; float rounding of
 * ±π can put it a few millionths of a degree past ±180. Each angle is `null` when the vehicle sends it as NaN,
 * infinite or past ±π, so one bad angle never hides the others.
 */
data class Attitude(val roll: Double?, val pitch: Double?, val yaw: Double?)

/**
 * What a HUD shows of the flight. Each value is `null` when the vehicle sends it outside its range: a speed or
 * climb rate that is NaN or infinite, a throttle above 100.
 *
 * @property airspeed in m/s, as the vehicle estimates it.
 * @property groundspeed in m/s.
 * @property climbRate in m/s: positive while climbing.
 * @property throttle in percent, 0 to 100.
 */
data class AirData(val airspeed: Double?, val groundspeed: Double?, val climbRate: Double?, val throttle: Int?)

/**
 * The vehicle's main battery, each reading `null` when the vehicle does not send it or it cannot be trusted.
 *
 * @property voltage in V; `null` without a monitor, and 0 only when a [healthy] monitor reads 0 V (a broken sense
 *   wire, or the pack unplugged while the autopilot runs on USB): an unhealthy one reading 0 V has no reading yet.
 *   An unhealthy monitor's other readings are kept, because ArduPilot keeps sending them after its battery failsafe
 *   has triggered, when they matter most; the HUD shows them as not vouched for.
 * @property current in A: negative while charging.
 * @property remaining energy left, in percent from 0 to 100.
 * @property monitored whether the vehicle has a battery monitor; without one the battery is unknown, never OK.
 * @property healthy whether the vehicle reports its battery healthy. ArduPilot reports it unhealthy both when the
 *   monitor fails and once its battery failsafe has triggered, which lasts until it reboots.
 */
data class Battery(
    val voltage: Double?,
    val current: Double?,
    val remaining: Int?,
    val monitored: Boolean,
    val healthy: Boolean,
)

/**
 * The mission item the vehicle flies towards or executes, as MISSION_CURRENT reports it (`common.xml`); a mission not
 * running names the item it would start or resume at.
 *
 * @property seq the item's index on the vehicle, home being 0; ArduPilot sends 0 when there is none.
 * @property total the items on the vehicle besides home, `null` when the vehicle does not say: never an empty mission.
 * @property active whether the mission is active in mission mode: `MISSION_STATE_ACTIVE` with `mission_mode` 1, which
 *   ArduCopter sends only in AUTO, also on the ground before any start: no sign that it flies.
 */
data class MissionCurrentItem(val seq: Int, val total: Int?, val active: Boolean)

/**
 * The vehicle's own pre-arm checks, as SYS_STATUS's `MAV_SYS_STATUS_PREARM_CHECK` bit reports them (`common.xml`).
 * ArduPilot always sets it [present], [enabled] when any arming check is enabled, and [healthy] while armed or while
 * its checks pass (`libraries/GCS_MAVLink/GCS.cpp`), so it says nothing in flight. It comes with the battery, in the
 * same SYS_STATUS, so its age is judged at [TelemetryKind.BATTERY]'s threshold.
 */
data class PreArmStatus(val present: Boolean, val enabled: Boolean, val healthy: Boolean)

/**
 * The quality of the vehicle's GPS fix, as its GPS receiver reports it. Each reading is `null` when the
 * receiver does not know it.
 *
 * @property satellitesVisible how many satellites the receiver sees.
 * @property hdop horizontal dilution of precision (unitless).
 * @property vdop vertical dilution of precision (unitless).
 * @property groundSpeed in m/s.
 * @property courseOverGround the direction of movement, not the heading, from 0 (north) up to 360 degrees;
 *   `null` past 359.99.
 * @property horizontalAccuracy position uncertainty, in m.
 * @property verticalAccuracy altitude uncertainty, in m.
 * @property yaw the heading a dual-antenna receiver measures, from 0 (north) up to 360 degrees; `null` past
 *   360.
 * @property ellipsoidAboveMsl what to add to a height above mean sea level to get the height above the WGS84 ellipsoid
 *   here, in m, from the two heights the receiver reports.
 */
data class GpsStatus(
    val fixType: GpsFixType,
    val satellitesVisible: Int?,
    val hdop: Double?,
    val vdop: Double?,
    val groundSpeed: Double?,
    val courseOverGround: Double?,
    val horizontalAccuracy: Double?,
    val verticalAccuracy: Double?,
    val yaw: Double?,
    val ellipsoidAboveMsl: Double? = null,
)
