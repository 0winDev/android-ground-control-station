package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
 * The route editor (REQ-061): the map, drawn by [map], takes the operator's taps and drags, and the list beside or
 * below it shows the route's items. `:app` opens it only while the operator may leave the flight screen and leaves it
 * on its own when a live vehicle arms or an emergency is raised (ADR 0007).
 */
@Composable
fun MissionScreen(
    onBack: () -> Unit,
    map: @Composable (RouteMapState, RouteMapActions) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MissionViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val upload by viewModel.uploader.state.collectAsStateWithLifecycle()
    val uploadActions = UploadActions(
        onShow = viewModel.uploader::onShow,
        onShowStatus = viewModel.uploader::onShowStatus,
        onConfirm = viewModel.uploader::onConfirm,
        onStop = viewModel.uploader::onStop,
        onDismiss = viewModel.uploader::onDismiss,
        onClose = viewModel.uploader::onClose,
    )
    MissionContent(
        state = state,
        typed = Typed(item = { viewModel.typed }, settings = { viewModel.settings.typed }),
        actions = MissionActions(
            onBack = onBack,
            onDelete = viewModel::onDeleteSelected,
            onEnd = viewModel::onEndChosen,
            map = RouteMapActions(
                onTap = viewModel::onMapTapped,
                onSelect = viewModel::onItemSelected,
                onMove = viewModel::onWaypointMoved,
            ),
            typing = TypingActions(
                onTyping = viewModel::onItemTyping,
                onHemisphere = viewModel::onHemisphereChosen,
                onApply = viewModel::onApplyTyped,
            ),
            settings = SettingsActions(
                onToggle = viewModel.settings::onToggle,
                onTyping = viewModel.settings::onTyping,
                onApply = viewModel.settings::onApply,
                onSave = viewModel.settings::onSave,
                onRoutes = viewModel.savedRoutes::onShow,
                onUpload = uploadActions.onShow,
            ),
        ),
        uploadLine = { upload.status?.let { UploadLine(it, uploadActions.onShowStatus) } },
        map = map,
        modifier = modifier,
    )
    UploadSheetDialog(upload, uploadActions)
    val savedRoutes by viewModel.savedRoutes.state.collectAsStateWithLifecycle()
    savedRoutes?.let {
        SavedRoutesDialog(
            state = it,
            inEditor = state.saved?.id,
            actions = SavedRoutesActions(
                onAction = viewModel.savedRoutes::onAction,
                onConfirm = viewModel.savedRoutes::onConfirm,
                onCancel = viewModel.savedRoutes::onCancel,
                onClose = viewModel.savedRoutes::onClose,
            ),
        )
    }
}

internal class MissionActions(
    val onBack: () -> Unit,
    val onDelete: () -> Unit,
    val onEnd: (RouteEnd) -> Unit,
    val map: RouteMapActions,
    val typing: TypingActions,
    val settings: SettingsActions,
)

internal class TypingActions(
    val onTyping: (item: Int, ItemField, text: String) -> Unit,
    val onHemisphere: (item: Int, Hemisphere) -> Unit,
    val onApply: (item: Int) -> Unit,
)

@Composable
internal fun MissionContent(
    state: MissionUiState,
    typed: Typed,
    actions: MissionActions,
    map: @Composable (RouteMapState, RouteMapActions) -> Unit,
    modifier: Modifier = Modifier,
    uploadLine: @Composable () -> Unit = {},
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val beside = mapBesidePanel(maxWidth, maxHeight)
        val short = maxHeight < CompactHeight
        val typing = keyboardShows()
        GcsCompact(enabled = maxWidth < CompactWidth || short) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                val mapBox: @Composable (Modifier) -> Unit = { boxModifier ->
                    Box(modifier = boxModifier) {
                        map(
                            RouteMapState(state.route, state.home, state.selected, state.session, state.violations),
                            actions.map,
                        )
                    }
                }
                val notes: @Composable () -> Unit = {
                    Notes(state)
                    uploadLine()
                }
                if (beside) {
                    Row(
                        modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                    ) {
                        mapBox(Modifier.fillMaxHeight().weight(1f))
                        Column(
                            modifier = Modifier.fillMaxHeight().width(SIDE_PANEL_WIDTH).imePadding(),
                            verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                        ) {
                            // On a phone on its side the keyboard leaves room for the field alone.
                            if (!(short && typing)) {
                                Header(state, typed, actions)
                                notes()
                            }
                            RouteItemList(state, typed, actions, modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                    ) {
                        Header(state, typed, actions)
                        notes()
                        MapAbovePanel(
                            typing = typing,
                            map = { mapBox(it) },
                            list = { RouteItemList(state, typed, actions, modifier = it) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** The list under the map, or over it while the keyboard shows: a map resized or removed would lose its camera. */
@Composable
private fun MapAbovePanel(
    typing: Boolean,
    map: @Composable (Modifier) -> Unit,
    list: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val room = maxHeight - GcsTheme.spacing.content
        map(Modifier.fillMaxWidth().height(room * MAP_SHARE))
        list(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(if (typing) maxHeight else room * (1 - MAP_SHARE))
                .background(MaterialTheme.colorScheme.background)
                .imePadding(),
        )
    }
}

@Composable
internal fun keyboardShows(): Boolean {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    return remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }.value
}

/**
 * The map beside the route's panel on a screen wide enough and wider than tall, as the prototype has it on a tablet;
 * on a phone held upright the panel goes above and below a map as wide as the screen.
 */
internal fun mapBesidePanel(width: Dp, height: Dp): Boolean = width >= CompactWidth && width > height

/** Half of a 640 dp phone on its side: the longest Spanish texts fit. */
private val SIDE_PANEL_WIDTH = 320.dp

/** The map's part of the height on a phone held upright: the map leads, and three rows still show. */
private const val MAP_SHARE = 0.565f

/** Delete stays in one place, away from the rows: in the selected row, a second tap there could delete a waypoint. */
@Composable
private fun Header(state: MissionUiState, typed: Typed, actions: MissionActions) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val backDescription = stringResource(R.string.mission_back_description)
        OutlinedButton(
            onClick = actions.onBack,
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
            // The settings' row says it too, but scrolls away with the list.
            if (state.unsaved || typed.unapplied) Note(stringResource(R.string.mission_not_saved))
        }
        val deleteDescription = stringResource(R.string.mission_delete_description)
        OutlinedButton(
            onClick = actions.onDelete,
            enabled = state.canDelete,
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.button)
                .semantics { contentDescription = deleteDescription },
        ) {
            Text(text = stringResource(R.string.mission_delete).uppercase())
        }
    }
}

@Composable
private fun Notes(state: MissionUiState) {
    state.homeNote?.let { note ->
        val text = stringResource(note.text(), RouteLimits.MAX_HOME_AGE.inWholeSeconds)
        // Without a home nothing is drawn around it; an old one is, and may be taken for the vehicle's.
        val color =
            if (note == HomeNote.UNKNOWN) MaterialTheme.colorScheme.onSurfaceVariant else GcsTheme.colors.caution
        Note(text, color = color, announced = true)
    }
    if (state.violations.isNotEmpty()) {
        Note(stringResource(R.string.mission_not_valid), color = MaterialTheme.colorScheme.error, announced = true)
    }
    state.violations.filter { it.isOfTheRoute }.forEach { ViolationNote(it, state.route) }
    if (state.full) {
        val full = pluralStringResource(R.plurals.mission_full, RouteLimits.MAX_ITEMS, RouteLimits.MAX_ITEMS)
        Note(full, color = MaterialTheme.colorScheme.error)
    } else if (state.waypointCount == 0) {
        Note(stringResource(R.string.mission_tap_to_add))
    }
}

/** [announced] when it comes on its own, not from the operator's touch. */
@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant, announced: Boolean = false) {
    Text(
        text = text,
        modifier = if (announced) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
    )
}

@StringRes
private fun HomeNote.text(): Int = when (this) {
    HomeNote.UNKNOWN -> R.string.mission_home_unknown
    HomeNote.RECORDING -> R.string.mission_home_recording
    HomeNote.LINK_LOST -> R.string.mission_home_link_lost
    HomeNote.STALE -> R.string.mission_home_stale
}
