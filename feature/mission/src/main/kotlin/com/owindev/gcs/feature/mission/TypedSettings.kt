package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing.withGeofenceRadius
import com.owindev.gcs.core.domain.route.saved.RouteName

/** The decimals a geofence radius is typed and shown with: centimetres, as an altitude. */
internal const val RADIUS_DECIMALS = 2

/**
 * What the operator typed for the route itself while its settings are open, as text; `null` for what was not touched.
 * [refused] are the fields out of their limits when they were applied.
 */
internal data class TypedSettings(
    val name: String? = null,
    val radius: String? = null,
    val refused: Set<SettingField> = emptySet(),
) {
    val unapplied: Boolean get() = name != null || radius != null

    fun with(field: SettingField, text: String): TypedSettings = when (field) {
        SettingField.NAME -> copy(name = text)
        SettingField.RADIUS -> copy(radius = text)
    }
}

internal enum class SettingField { NAME, RADIUS }

/** The route's name and the route with everything typed, or the fields that were refused. */
internal sealed interface SettingsResult {

    data class Applied(val name: RouteName?, val route: Route) : SettingsResult

    data class Refused(val fields: Set<SettingField>) : SettingsResult
}

internal fun TypedSettings.applyTo(name: RouteName?, route: Route): SettingsResult {
    val newName = if (this.name == null) name else RouteName.of(this.name)
    val newRoute = when (radius) {
        null -> route
        else -> numberOf(radius, RADIUS_DECIMALS)?.let { route.withGeofenceRadius(it) }
    }
    val refused = setOfNotNull(
        SettingField.NAME.takeIf { this.name != null && newName == null },
        SettingField.RADIUS.takeIf { newRoute == null },
    )
    return if (newRoute == null || refused.isNotEmpty()) {
        SettingsResult.Refused(refused)
    } else {
        SettingsResult.Applied(newName, newRoute)
    }
}
