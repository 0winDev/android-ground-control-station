package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.owindev.gcs.core.designsystem.layout.CompactHeight
import com.owindev.gcs.core.designsystem.layout.CompactWidth
import com.owindev.gcs.core.designsystem.theme.GcsCompact
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteLimits

/**
 * The route editor (REQ-061): the map, drawn by [map], takes the operator's taps and drags; the bar below deletes the
 * selected waypoint and chooses the route's end. `:app` opens it only while the operator may leave the flight screen
 * and leaves it on its own when a live vehicle arms or an emergency is raised (ADR 0007).
 */
@Composable
fun MissionScreen(
    onBack: () -> Unit,
    map: @Composable (RouteMapState, RouteMapActions) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MissionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MissionContent(
        state = state,
        actions = MissionActions(
            onBack = onBack,
            onDelete = viewModel::onDeleteSelected,
            onEnd = viewModel::onEndChosen,
            map = RouteMapActions(
                onTap = viewModel::onMapTapped,
                onSelect = viewModel::onWaypointSelected,
                onMove = viewModel::onWaypointMoved,
            ),
        ),
        map = map,
        modifier = modifier,
    )
}

internal class MissionActions(
    val onBack: () -> Unit,
    val onDelete: () -> Unit,
    val onEnd: (RouteEnd) -> Unit,
    val map: RouteMapActions,
)

@Composable
internal fun MissionContent(
    state: MissionUiState,
    actions: MissionActions,
    map: @Composable (RouteMapState, RouteMapActions) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val beside = mapBesidePanel(maxWidth, maxHeight)
        GcsCompact(enabled = maxWidth < CompactWidth || maxHeight < CompactHeight) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val mapBox: @Composable (Modifier) -> Unit = { boxModifier ->
                    Box(modifier = boxModifier) {
                        map(RouteMapState(state.route, state.home, state.selected), actions.map)
                    }
                }
                if (beside) {
                    Row(
                        modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                    ) {
                        mapBox(Modifier.fillMaxHeight().weight(1f))
                        Column(
                            modifier = Modifier.fillMaxHeight().width(SIDE_PANEL_WIDTH),
                            verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                        ) {
                            Header(state, onBack = actions.onBack)
                            Notes(state)
                            Spacer(modifier = Modifier.weight(1f))
                            Toolbar(state, actions)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                    ) {
                        Header(state, onBack = actions.onBack)
                        Notes(state)
                        mapBox(Modifier.fillMaxWidth().weight(1f))
                        Toolbar(state, actions)
                    }
                }
            }
        }
    }
}

/**
 * The map beside the route's panel on a screen wide enough and wider than tall, as the prototype has it on a tablet;
 * on a phone held upright the panel goes above and below a map as wide as the screen.
 */
internal fun mapBesidePanel(width: Dp, height: Dp): Boolean = width >= CompactWidth && width > height

/** Half of a 640 dp phone on its side: the longest Spanish texts fit, and Delete wraps above the end. */
private val SIDE_PANEL_WIDTH = 320.dp

@Composable
private fun Header(state: MissionUiState, onBack: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val backDescription = stringResource(R.string.mission_back_description)
        OutlinedButton(
            onClick = onBack,
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.button)
                .semantics { contentDescription = backDescription },
        ) {
            Text(text = stringResource(R.string.mission_back).uppercase())
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.mission_title).uppercase(), style = MaterialTheme.typography.titleLarge)
            Text(
                text = pluralStringResource(R.plurals.mission_waypoint_count, state.waypointCount, state.waypointCount),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Notes(state: MissionUiState) {
    if (state.home == null) Note(stringResource(R.string.mission_home_unknown))
    if (state.full) {
        val full = pluralStringResource(R.plurals.mission_full, RouteLimits.MAX_ITEMS, RouteLimits.MAX_ITEMS)
        Note(full, color = MaterialTheme.colorScheme.error)
    } else if (state.waypointCount == 0) {
        Note(stringResource(R.string.mission_tap_to_add))
    }
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text = text, style = MaterialTheme.typography.bodyMedium, color = color)
}

/** Delete and the end apart, so a tap meant for one never lands on the other; they wrap on a phone, never cut. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Toolbar(state: MissionUiState, actions: MissionActions) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = actions.onDelete,
            enabled = state.canDelete,
            modifier = Modifier.heightIn(min = GcsTheme.sizes.button),
        ) {
            Text(text = stringResource(R.string.mission_delete).uppercase())
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = stringResource(R.string.mission_end).uppercase(), style = MaterialTheme.typography.labelLarge)
            EndChip(RouteEnd.RETURN_TO_LAUNCH, R.string.mission_end_rtl, state.end, actions.onEnd)
            EndChip(RouteEnd.LAND, R.string.mission_end_land, state.end, actions.onEnd)
        }
    }
}

@Composable
private fun EndChip(end: RouteEnd, @StringRes label: Int, chosen: RouteEnd?, onEnd: (RouteEnd) -> Unit) {
    FilterChip(
        selected = chosen == end,
        onClick = { onEnd(end) },
        label = { Text(text = stringResource(label).uppercase()) },
        modifier = Modifier.heightIn(min = GcsTheme.sizes.minTouchTarget),
    )
}
