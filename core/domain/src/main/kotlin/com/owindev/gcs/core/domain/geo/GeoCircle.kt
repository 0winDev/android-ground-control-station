package com.owindev.gcs.core.domain.geo

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A WGS84 position in degrees. */
data class GeoPoint(val latitude: Double, val longitude: Double)

/**
 * The geofence circle as REQ-055 judges it, to draw: points r from a centre on [LocalPlane]'s local plane, north =
 * r cos θ and east = r sin θ, turned into degrees with WGS84's radii of curvature at the centre's latitude φ₀:
 * Δφ = north / M(φ₀), Δλ = east / (N(φ₀) cos φ₀). At 500 m each point is r away within 7.5 mm at 45° and 21 mm at
 * 70°, by [LocalPlane] and by GeographicLib alike (`tools/geo/route_reference.py`).
 */
object GeoCircle {

    /** Points on the circle: the polygon's sides stay 15 cm inside a 500 m circle at most, r (1 − cos(π / 128)). */
    const val POINTS = 128

    private const val MAX_LATITUDE = 90.0
    private const val FULL_TURN = 2 * PI

    /**
     * [POINTS] points clockwise from north around a centre, the first repeated last to close the ring. Longitudes run
     * on past ±180° rather than wrap, so a ring over the antimeridian stays one ring. Empty for a pole, a radius that
     * is not positive or a value that is not finite.
     */
    fun around(latitude: Double, longitude: Double, radiusMetres: Double): List<GeoPoint> {
        val valid = latitude > -MAX_LATITUDE && latitude < MAX_LATITUDE && longitude.isFinite() &&
            radiusMetres.isFinite() && radiusMetres > 0.0
        if (!valid) return emptyList()
        val phi = Math.toRadians(latitude)
        val metresPerRadianNorth = LocalPlane.meridionalRadius(phi)
        val metresPerRadianEast = LocalPlane.primeVerticalRadius(phi) * cos(phi)
        return (0..POINTS).map { index ->
            val bearing = FULL_TURN * (index % POINTS) / POINTS
            GeoPoint(
                latitude = latitude + Math.toDegrees(radiusMetres * cos(bearing) / metresPerRadianNorth),
                longitude = longitude + Math.toDegrees(radiusMetres * sin(bearing) / metresPerRadianEast),
            )
        }
    }
}
