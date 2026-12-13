package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.geo.Mgrs
import com.owindev.gcs.core.domain.geo.mgrsOf
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteItemEditing
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

/**
 * A waypoint's latitude and longitude to type over, without a sign, which number keyboards often lack: the hemisphere
 * is chosen beside each. Its MGRS reference (REQ-027) is the route's, so it hides while a typed position waits.
 */
@Composable
internal fun PositionFields(
    item: Int,
    waypoint: RouteItem.Waypoint,
    typed: TypedItem,
    refused: Set<ItemField>,
    actions: TypingActions,
    onDone: () -> Unit,
) {
    val firstRefused = ItemField.entries.firstOrNull { it in refused }
    val south = typed.south ?: (waypoint.latitude < 0)
    val west = typed.west ?: (waypoint.longitude < 0)
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        DegreesRow(
            text = typed.latitude ?: degreesText(waypoint.latitude),
            onText = { actions.onTyping(item, ItemField.LATITUDE, it) },
            label = R.string.mission_field_latitude,
            limit = RouteItemEditing.MAX_LATITUDE.takeIf { ItemField.LATITUDE in refused },
            onDone = onDone,
            modifier = Modifier.inSightWhen(firstRefused == ItemField.LATITUDE),
        ) {
            HemisphereChip(R.string.mission_north, R.string.mission_north_description, chosen = !south) {
                actions.onHemisphere(item, Hemisphere.NORTH)
            }
            HemisphereChip(R.string.mission_south, R.string.mission_south_description, chosen = south) {
                actions.onHemisphere(item, Hemisphere.SOUTH)
            }
        }
        DegreesRow(
            text = typed.longitude ?: degreesText(waypoint.longitude),
            onText = { actions.onTyping(item, ItemField.LONGITUDE, it) },
            label = R.string.mission_field_longitude,
            limit = RouteItemEditing.MAX_LONGITUDE.takeIf { ItemField.LONGITUDE in refused },
            onDone = onDone,
            modifier = Modifier.inSightWhen(firstRefused == ItemField.LONGITUDE),
        ) {
            HemisphereChip(R.string.mission_east, R.string.mission_east_description, chosen = !west) {
                actions.onHemisphere(item, Hemisphere.EAST)
            }
            HemisphereChip(R.string.mission_west, R.string.mission_west_description, chosen = west) {
                actions.onHemisphere(item, Hemisphere.WEST)
            }
        }
        val mgrs = when (val grid = mgrsOf(waypoint.latitude, waypoint.longitude)) {
            is Mgrs.Grid -> grid.toString()
            Mgrs.NotAvailable -> stringResource(R.string.mission_mgrs_not_available)
        }
        Text(
            text = stringResource(
                R.string.mission_mgrs,
                if (typed.positionUnapplied) stringResource(R.string.mission_mgrs_after_apply) else mgrs,
            ),
            style = GcsTheme.telemetryTypography.coordinate,
        )
    }
}

/** [limit] is the most degrees the field takes, said once it was refused. */
@Composable
private fun DegreesRow(
    text: String,
    onText: (String) -> Unit,
    @StringRes label: Int,
    limit: Double?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    hemispheres: @Composable () -> Unit,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NumberField(
            text = text,
            onText = onText,
            label = label,
            onDone = onDone,
            modifier = Modifier.weight(1f),
            error = limit?.let {
                stringResource(R.string.mission_refused_degrees, it.roundToInt(), RouteItemEditing.DEGREE_DECIMALS)
            },
        )
        hemispheres()
    }
}

@Composable
private fun HemisphereChip(@StringRes letter: Int, @StringRes name: Int, chosen: Boolean, onChoose: () -> Unit) {
    val description = stringResource(name)
    FilterChip(
        selected = chosen,
        onClick = { if (!chosen) onChoose() },
        label = { Text(text = stringResource(letter)) },
        modifier = Modifier
            .heightIn(min = GcsTheme.sizes.minTouchTarget)
            .widthIn(min = GcsTheme.sizes.minTouchTarget)
            .semantics { contentDescription = description },
    )
}

@Composable
private fun degreesText(degrees: Double): String = decimalText(
    value = degrees.absoluteValue,
    maxDecimals = RouteItemEditing.DEGREE_DECIMALS,
    locale = LocalConfiguration.current.locales[0],
)
