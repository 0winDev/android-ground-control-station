package com.owindev.gcs.feature.mission

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import kotlinx.coroutines.delay

/**
 * The saved routes (REQ-061): a tap on one opens it in the editor, and a new one can be started. [inEditor] is the one
 * being edited. What would lose something is asked first, in place of the list.
 */
@Composable
internal fun SavedRoutesDialog(state: SavedRoutesState, inEditor: RouteId?, actions: SavedRoutesActions) {
    if (state.asking != null) {
        Question(state.asking, inEditor, onConfirm = actions.onConfirm, onCancel = actions.onCancel)
        return
    }
    AlertDialog(
        onDismissRequest = actions.onClose,
        title = { Text(text = stringResource(R.string.mission_routes_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
                state.problem?.let { Problem(it) }
                when {
                    state.unreadable -> Failure(stringResource(R.string.mission_routes_unreadable))
                    state.routes?.isEmpty() == true -> Text(text = stringResource(R.string.mission_routes_empty))
                    else -> Routes(state.routes.orEmpty(), inEditor, actions.onAction)
                }
            }
        },
        confirmButton = {
            DialogButton(stringResource(R.string.mission_routes_new), onClick = { actions.onAction(RouteAction.New) })
        },
        dismissButton = { DialogButton(stringResource(R.string.mission_routes_close), onClick = actions.onClose) },
    )
}

internal class SavedRoutesActions(
    val onAction: (RouteAction) -> Unit,
    val onConfirm: () -> Unit,
    val onCancel: () -> Unit,
    val onClose: () -> Unit,
)

@Composable
private fun Routes(routes: List<SavedRoute>, inEditor: RouteId?, onAction: (RouteAction) -> Unit) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        items(items = routes, key = { it.id.value }) { route ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SavedRouteRow(
                    route = route,
                    inEditor = route.id == inEditor,
                    onClick = { onAction(RouteAction.Open(route)) },
                    modifier = Modifier.weight(1f),
                )
                val description = stringResource(R.string.mission_routes_delete_description, route.name.text)
                DialogButton(
                    text = stringResource(R.string.mission_delete),
                    onClick = { onAction(RouteAction.Delete(route)) },
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
    }
}

@Composable
private fun SavedRouteRow(route: SavedRoute, inEditor: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(width = 1.dp, color = colors.outline),
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.minTouchTarget)
                .padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip),
        ) {
            val waypoints = route.route.items.count { it is RouteItem.Waypoint }
            Text(text = route.name.text, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = pluralStringResource(R.plurals.mission_waypoint_count, waypoints, waypoints),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            if (inEditor) {
                Text(
                    text = stringResource(R.string.mission_routes_in_editor),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.primary,
                )
            }
        }
    }
}

/** Takes no yes at first: the second tap of a double tap on the list would give it unread. */
@Composable
private fun Question(asking: RouteAction, inEditor: RouteId?, onConfirm: () -> Unit, onCancel: () -> Unit) {
    var armed by remember(asking) { mutableStateOf(false) }
    LaunchedEffect(asking) {
        delay(DOUBLE_TAP_MILLIS)
        armed = true
    }
    val deleted = (asking as? RouteAction.Delete)?.route
    val title = if (deleted != null) R.string.mission_delete_route_title else R.string.mission_discard_title
    val confirm = if (deleted != null) R.string.mission_delete else R.string.mission_discard_confirm
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(text = stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
                if (deleted == null) {
                    Text(text = stringResource(R.string.mission_discard_body))
                } else {
                    Text(text = stringResource(R.string.mission_delete_route_body, deleted.name.text))
                    if (deleted.id == inEditor) Text(text = stringResource(R.string.mission_delete_route_in_editor))
                }
            }
        },
        confirmButton = { DialogButton(stringResource(confirm), onClick = onConfirm, enabled = armed) },
        dismissButton = { DialogButton(stringResource(R.string.mission_question_cancel), onClick = onCancel) },
    )
}

@Composable
private fun Problem(problem: RouteProblem) {
    val text = when (problem) {
        RouteProblem.NOT_OPENED -> R.string.mission_routes_not_opened
        RouteProblem.NOT_DELETED -> R.string.mission_routes_not_deleted
    }
    Failure(stringResource(text))
}

@Composable
private fun Failure(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun DialogButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = GcsTheme.sizes.minTouchTarget),
        enabled = enabled,
    ) {
        Text(text = text.uppercase())
    }
}
