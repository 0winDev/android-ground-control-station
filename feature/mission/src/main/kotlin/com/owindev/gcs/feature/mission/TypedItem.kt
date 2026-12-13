package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEdit
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteItemEditing.DEGREE_DECIMALS
import com.owindev.gcs.core.domain.route.RouteItemEditing.withAltitude
import com.owindev.gcs.core.domain.route.RouteItemEditing.withHold
import com.owindev.gcs.core.domain.route.RouteItemEditing.withLatitude
import com.owindev.gcs.core.domain.route.RouteItemEditing.withLongitude
import com.owindev.gcs.core.domain.route.RouteLimits
import kotlin.math.absoluteValue

/**
 * What the operator typed for one item, as text; `null` for what was not touched, which stays exactly as it was. The
 * degrees have no sign: [south] and [west] give it, each on its own so that choosing one never rewrites the text.
 */
internal data class TypedItem(
    val altitude: String? = null,
    val hold: String? = null,
    val latitude: String? = null,
    val south: Boolean? = null,
    val longitude: String? = null,
    val west: Boolean? = null,
) {

    val positionUnapplied: Boolean get() = listOfNotNull(latitude, south, longitude, west).isNotEmpty()

    /** Whether the screen shows something the route does not hold: it must not be saved or sent meanwhile. */
    val unapplied: Boolean get() = this != TypedItem()

    fun with(field: ItemField, text: String): TypedItem = when (field) {
        ItemField.ALTITUDE -> copy(altitude = text)
        ItemField.HOLD -> copy(hold = text)
        ItemField.LATITUDE -> copy(latitude = text)
        ItemField.LONGITUDE -> copy(longitude = text)
    }

    fun with(hemisphere: Hemisphere): TypedItem = when (hemisphere) {
        Hemisphere.NORTH -> copy(south = false)
        Hemisphere.SOUTH -> copy(south = true)
        Hemisphere.EAST -> copy(west = false)
        Hemisphere.WEST -> copy(west = true)
    }

    fun withoutPosition(): TypedItem = copy(latitude = null, south = null, longitude = null, west = null)
}

/** What of an item can be typed. */
enum class ItemField {
    ALTITUDE,
    HOLD,
    LATITUDE,
    LONGITUDE,
    ;

    companion object {
        val Position: Set<ItemField> = setOf(LATITUDE, LONGITUDE)
    }
}

enum class Hemisphere { NORTH, SOUTH, EAST, WEST }

/** The route with everything typed, or the fields that were refused and the route as it was: never part of it. */
internal sealed interface TypedResult {

    data class Applied(val route: Route) : TypedResult

    data class Refused(val fields: Set<ItemField>) : TypedResult
}

internal fun Route.withTyped(item: Int, typed: TypedItem): TypedResult {
    val waypoint = items.getOrNull(item) as? RouteItem.Waypoint
    val latitude = signedDegrees(typed.latitude, typed.south, waypoint?.latitude)
    val longitude = signedDegrees(typed.longitude, typed.west, waypoint?.longitude)
    val edits = listOfNotNull<Pair<ItemField, Route.() -> RouteEdit>>(
        typed.altitude?.let { text ->
            ItemField.ALTITUDE to { withAltitude(item, typedNumber(text, RouteLimits.ALTITUDE_DECIMALS)) }
        },
        typed.hold?.let { text -> ItemField.HOLD to { withHold(item, typedNumber(text, maxDecimals = 0)) } },
        latitude?.let { ItemField.LATITUDE to { withLatitude(item, it) } },
        longitude?.let { ItemField.LONGITUDE to { withLongitude(item, it) } },
    )
    var route = this
    val refused = edits.mapNotNullTo(mutableSetOf()) { (field, edit) ->
        when (val result = route.edit()) {
            is RouteEdit.Edited -> null.also { route = result.route }
            else -> field
        }
    }
    return if (refused.isEmpty()) TypedResult.Applied(route) else TypedResult.Refused(refused)
}

/** The typed degrees and hemisphere, each from [current] if it was not touched; `null` if neither was. */
private fun signedDegrees(text: String?, negative: Boolean?, current: Double?): Double? {
    if (text == null && negative == null) return null
    val degrees = text?.let { typedNumber(it, DEGREE_DECIMALS) } ?: current?.absoluteValue ?: Double.NaN
    // Subtracted, not negated: -0.0 is a different value from the 0.0 a saved route gives back.
    return if (negative ?: (current != null && current < 0)) 0.0 - degrees else degrees
}

/** Text that is no number is NaN, which every limit refuses. */
private fun typedNumber(text: String, maxDecimals: Int): Double = numberOf(text, maxDecimals) ?: Double.NaN
