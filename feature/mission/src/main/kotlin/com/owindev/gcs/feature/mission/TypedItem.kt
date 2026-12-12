package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEdit
import com.owindev.gcs.core.domain.route.RouteItemEditing.withAltitude
import com.owindev.gcs.core.domain.route.RouteItemEditing.withHold

/** What the operator typed for one item, as text; `null` for what was not touched, which stays exactly as it was. */
internal data class TypedItem(val altitude: String? = null, val hold: String? = null) {

    /** Whether the screen shows something the route does not hold: it must not be saved or sent meanwhile. */
    val unapplied: Boolean get() = this != TypedItem()

    fun with(field: ItemField, text: String): TypedItem = when (field) {
        ItemField.ALTITUDE -> copy(altitude = text)
        ItemField.HOLD -> copy(hold = text)
    }
}

/** What of an item can be typed. */
enum class ItemField { ALTITUDE, HOLD }

/** The route with everything typed, or the fields that were refused and the route as it was: never part of it. */
internal sealed interface TypedResult {

    data class Applied(val route: Route) : TypedResult

    data class Refused(val fields: Set<ItemField>) : TypedResult
}

internal fun Route.withTyped(item: Int, typed: TypedItem): TypedResult {
    val edits = listOfNotNull<Pair<ItemField, Route.() -> RouteEdit>>(
        typed.altitude?.let { text ->
            ItemField.ALTITUDE to { withAltitude(item, typedNumber(text, ALTITUDE_DECIMALS)) }
        },
        typed.hold?.let { text -> ItemField.HOLD to { withHold(item, typedNumber(text, maxDecimals = 0)) } },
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

/** Text that is no number is NaN, which every limit refuses. */
private fun typedNumber(text: String, maxDecimals: Int): Double = numberOf(text, maxDecimals) ?: Double.NaN

/** Centimetres, the finest altitude ArduCopter keeps. */
internal const val ALTITUDE_DECIMALS = 2
