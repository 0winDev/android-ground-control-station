package com.owindev.gcs.core.domain.route

/**
 * How far the vehicle is along the mission it flies (REQ-060). Items are numbered as the vehicle holds them, home being
 * 0, so the route's take off is item 1, as QGroundControl numbers it.
 *
 * @property current the item flown towards or executed now, from 1.
 * @property completed the items before [current], from 0, never negative: where the vehicle is, not what it flew, so an
 *   item another GCS set the vehicle to counts the ones it skipped.
 * @property total the mission's items besides home, as the vehicle counts them.
 */
data class RouteProgress(val current: Int, val completed: Int, val total: RouteTotal)

/** A mission's size as MISSION_CURRENT gives it: home is never counted. */
sealed interface RouteTotal {

    data class Known(val items: Int) : RouteTotal

    /** The vehicle sent 0 ("not supported", also when the field is missing) or 65535 ("no mission"). */
    data object Unknown : RouteTotal
}
