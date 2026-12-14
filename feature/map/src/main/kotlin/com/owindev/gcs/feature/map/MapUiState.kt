package com.owindev.gcs.feature.map

import com.owindev.gcs.core.domain.route.Route
import kotlin.time.Duration

/**
 * What the map shows (REQ-034): the active vehicle, its home and its trail, and whether the camera follows the
 * vehicle. Each part is `null` or empty until it is known. [route] is the editor's, drawn only with a waypoint and
 * never during a replay, which is another flight; [progress] marks it only while the vehicle holds that route.
 */
data class MapUiState(
    val vehicle: MapVehicle? = null,
    val home: MapPoint? = null,
    val trail: List<List<MapPoint>> = emptyList(),
    val following: Boolean = true,
    val route: Route? = null,
    val progress: MapProgress? = null,
)

/**
 * The item the vehicle flies or does now, [current], numbered as the vehicle holds the route, home being 0 (REQ-060);
 * the ones before it are completed. [staleAge] is `null` while fresh, otherwise its age as shown (REQ-026).
 */
data class MapProgress(val current: Int, val staleAge: Duration? = null)

/** A place on the map, in degrees, WGS84. */
data class MapPoint(val latitude: Double, val longitude: Double)

/** The active vehicle where it was last reported, and how far that position can be trusted ([shown]). */
data class MapVehicle(
    val systemId: Int,
    val position: MapPoint,
    val heading: Double?,
    val altitudeAboveHome: Double,
    val shown: PositionShown,
)

/** How the vehicle's position is drawn: [Live] only when it can be trusted now; every other case greyed. */
sealed interface PositionShown {

    data object Live : PositionShown

    /** Fresh, but without a fresh 3D fix behind it (REQ-029). */
    data object NotVerified : PositionShown

    /** No position for longer than its staleness threshold (REQ-026); [age] as the HUD shows ages. */
    data class Stale(val age: Duration) : PositionShown

    /**
     * The vehicle's link is lost (REQ-017); [age], in whole seconds, is the time since its last HEARTBEAT, as on the
     * HUD's banner, or the position's own when it had already stopped arriving then.
     */
    data class LinkLost(val age: Duration) : PositionShown
}
