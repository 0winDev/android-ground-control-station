package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteLimits

/**
 * The route's settings and then its items in order (REQ-061), each with its altitude above home and the length of the
 * leg into it, and what is wrong with it under its row (REQ-055). A tap on the take off or a waypoint selects it, which
 * opens its values under its row; the end's row chooses RTL or land. The selected row is scrolled into sight
 * when the selection comes from the map, and the first field refused when what was typed is: with its values open, a row
 * can be taller than a phone's list.
 */
@Composable
internal fun RouteItemList(
    state: MissionUiState,
    typed: Typed,
    actions: MissionActions,
    modifier: Modifier = Modifier,
) {
    val rows = remember(state.route, state.home) { routeRows(state.route, state.home) }
    val listState = rememberLazyListState()
    val typing = keyboardShows()
    LaunchedEffect(state.selected, state.refused, typing) {
        // While the keyboard shows, the field typed in is what stays in sight.
        if (typing) return@LaunchedEffect
        // The row grows with its values, so it is judged once it is laid out with them.
        withFrameNanos { }
        val selected = SETTINGS_ROWS + (state.selected ?: return@LaunchedEffect)
        when {
            state.refused.isEmpty() -> if (!listState.showsWhole(selected)) listState.animateScrollToItem(selected)
            !listState.shows(selected) -> listState.scrollToItem(selected)
        }
    }
    LazyColumn(
        modifier = modifier,
        state = listState,
        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
    ) {
        item { RouteSettings(state, typed, actions.settings) }
        itemsIndexed(rows) { item, row ->
            when (row) {
                is RouteRow.TakeOff -> SelectableRow(selected = item == state.selected, onClick = {
                    actions.map.onSelect(item)
                }) {
                    RowTitle(number = null, title = R.string.mission_item_take_off)
                    Altitude(row.altitudeMetres)
                }

                is RouteRow.Waypoint -> SelectableRow(selected = item == state.selected, onClick = {
                    actions.map.onSelect(item)
                }) {
                    RowTitle(number = row.number, title = R.string.mission_item_waypoint)
                    row.leg?.let { Leg(it) }
                    Altitude(row.altitudeMetres)
                }

                is RouteRow.End -> EndRow(chosen = row.end, onEnd = actions.onEnd)
            }
            state.violations.filter { it.item == item }.forEach { ViolationNote(it, state.route) }
            if (item == state.selected) {
                ItemDetails(item, state.route.items[item], typed.item(), state.refused, actions.typing)
            }
        }
    }
}

/** The rows above the route's first item. */
private const val SETTINGS_ROWS = 1

private fun LazyListState.shows(item: Int): Boolean = layoutInfo.visibleItemsInfo.any { it.index == item }

private fun LazyListState.showsWhole(item: Int): Boolean = layoutInfo.visibleItemsInfo.any {
    it.index == item &&
        it.offset >= layoutInfo.viewportStartOffset &&
        it.offset + it.size <= layoutInfo.viewportEndOffset
}

@Composable
private fun SelectableRow(selected: Boolean, onClick: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = if (selected) colors.surfaceVariant else colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(
            width = if (selected) SELECTED_BORDER else BORDER,
            color = if (selected) colors.primary else colors.outline,
        ),
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.minTouchTarget)
                .padding(horizontal = GcsTheme.spacing.chipPadding),
            horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun RowScope.RowTitle(number: Int?, @StringRes title: Int) {
    if (number != null) Text(text = number.toString(), style = GcsTheme.telemetryTypography.value)
    Text(text = stringResource(title), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Leg(leg: LegLength) {
    val length = when (leg) {
        is LegLength.Metres -> stringResource(R.string.mission_leg_metres, leg.value)
        is LegLength.Kilometres -> stringResource(R.string.mission_leg_kilometres, leg.value)
        LegLength.Far -> stringResource(R.string.mission_leg_far)
    }
    Measure(
        text = length,
        description = stringResource(R.string.mission_leg_description, length),
        modifier = Modifier.padding(end = GcsTheme.spacing.chip),
    )
}

@Composable
private fun Altitude(metres: Double) {
    val altitude = decimalText(metres, RouteLimits.ALTITUDE_DECIMALS, LocalConfiguration.current.locales[0])
    Measure(
        text = stringResource(R.string.mission_altitude, altitude),
        description = stringResource(R.string.mission_altitude_description, altitude),
    )
}

@Composable
private fun Measure(text: String, description: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.semantics { contentDescription = description },
        maxLines = 1,
        style = GcsTheme.telemetryTypography.coordinate,
    )
}

@Composable
private fun EndRow(chosen: RouteEnd, onEnd: (RouteEnd) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = GcsTheme.spacing.chipPadding),
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.mission_end),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
        )
        EndChip(RouteEnd.RETURN_TO_LAUNCH, R.string.mission_end_rtl, chosen, onEnd)
        EndChip(RouteEnd.LAND, R.string.mission_end_land, chosen, onEnd)
    }
}

@Composable
private fun EndChip(end: RouteEnd, @StringRes label: Int, chosen: RouteEnd, onEnd: (RouteEnd) -> Unit) {
    FilterChip(
        selected = chosen == end,
        onClick = { onEnd(end) },
        label = { Text(text = stringResource(label).uppercase()) },
        modifier = Modifier.heightIn(min = GcsTheme.sizes.minTouchTarget),
    )
}

private val BORDER = 1.dp
private val SELECTED_BORDER = 2.dp
