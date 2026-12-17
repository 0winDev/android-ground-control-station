package com.owindev.gcs.feature.hud

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.alert.AlertLevel

/** The route's line (REQ-058, REQ-060): a caution while the route cannot start, then where the vehicle is in it. */
@Composable
internal fun FlightRouteLines(line: FlightRouteLine?, modifier: Modifier = Modifier) {
    when (line) {
        null -> Unit

        is FlightRouteLine.NotRead -> RouteCaution(
            text = stringResource(
                id = if (line.failed) R.string.hud_route_not_read_failed else R.string.hud_route_not_read,
            ),
            modifier = modifier,
        )

        FlightRouteLine.Differs -> RouteCaution(
            text = stringResource(id = R.string.hud_route_differs),
            modifier = modifier,
        )

        is FlightRouteLine.Progress -> RouteProgressLine(progress = line, modifier = modifier)
    }
}

@Composable
private fun RouteProgressLine(progress: FlightRouteLine.Progress, modifier: Modifier = Modifier) {
    val stale = progress.staleFor != null
    Surface(modifier = modifier, shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier = Modifier.padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip),
        ) {
            Text(
                text = flightRouteText(progress),
                style = MaterialTheme.typography.bodyMedium,
                color = if (stale) GcsTheme.colors.stale else MaterialTheme.colorScheme.onSurface,
            )
            // Said in words next to the grey, so staleness is never told by colour alone.
            progress.staleFor?.let {
                Text(text = ageText(it), style = MaterialTheme.typography.bodySmall, color = GcsTheme.colors.stale)
            }
        }
    }
}

/** A caution with an icon and text, never color alone; [slim] where each dp it takes could cover the vehicle. */
@Composable
internal fun RouteCaution(text: String, modifier: Modifier = Modifier, slim: Boolean = false) =
    LevelLine(text = text, level = AlertLevel.CAUTION, modifier = modifier, slim = slim)

/** [text] on its [level]'s colours and beside its icon; [slim] as in [RouteCaution]. */
@Composable
internal fun LevelLine(text: String, level: AlertLevel, modifier: Modifier = Modifier, slim: Boolean = false) {
    val style = styleOf(level)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = ChipShape,
        color = style.container,
        contentColor = style.content,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = GcsTheme.spacing.chipPadding,
                vertical = if (slim) SlimPadding else GcsTheme.spacing.chipPadding,
            ),
            horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Decorative: the text next to it carries the warning.
            Icon(
                painter = painterResource(id = style.icon),
                contentDescription = null,
                modifier = Modifier.size(if (slim) SlimIcon else NormalIcon),
            )
            Text(text = text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun flightRouteText(progress: FlightRouteLine.Progress): String {
    val (withTotal, withoutTotal) = if (progress.replay) {
        R.string.hud_route_replay_item_of to R.string.hud_route_replay_item
    } else {
        R.string.hud_route_item_of to R.string.hud_route_item
    }
    return if (progress.total == null) {
        stringResource(id = withoutTotal, progress.current)
    } else {
        stringResource(id = withTotal, progress.current, progress.total)
    }
}

private val SlimPadding = 4.dp
private val SlimIcon = 18.dp
private val NormalIcon = 24.dp
