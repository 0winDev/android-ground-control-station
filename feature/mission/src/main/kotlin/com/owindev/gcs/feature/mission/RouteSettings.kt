package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteLimits
import com.owindev.gcs.core.domain.route.saved.RouteName
import kotlin.math.roundToInt

/** What is typed in the editor and not applied, read as late as possible: it changes with each key. */
internal class Typed(val item: () -> TypedItem, val settings: () -> TypedSettings?) {
    val unapplied: Boolean get() = item().unapplied || settings()?.unapplied == true
}

internal class SettingsActions(
    val onToggle: () -> Unit,
    val onTyping: (SettingField, text: String) -> Unit,
    val onApply: () -> Unit,
    val onSave: () -> Unit,
    val onRoutes: () -> Unit,
    val onUpload: () -> Unit,
)

/**
 * The route's name, its geofence radius and whether it is saved (REQ-061). A tap opens the first two to type over.
 * Save and Upload wait while something typed is not applied: the operator would see a value the route does not have.
 */
@Composable
internal fun RouteSettings(state: MissionUiState, typed: Typed, actions: SettingsActions) {
    val settings = typed.settings()
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        Summary(state, unapplied = typed.unapplied, onClick = actions.onToggle, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
            Action(
                label = R.string.mission_save,
                description = R.string.mission_save_description,
                onClick = actions.onSave,
                enabled = state.unsaved && !typed.unapplied,
            )
            Action(
                label = R.string.mission_routes,
                description = R.string.mission_routes_description,
                onClick = actions.onRoutes,
            )
            Action(
                label = R.string.mission_upload,
                description = R.string.mission_upload_description,
                onClick = actions.onUpload,
                enabled = !typed.unapplied,
            )
        }
        if (settings != null) SettingsFields(state, settings, actions)
    }
}

@Composable
private fun RowScope.Action(
    @StringRes label: Int,
    @StringRes description: Int,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val spoken = stringResource(description)
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = GcsTheme.sizes.button)
            .semantics { contentDescription = spoken },
        contentPadding = PaddingValues(horizontal = GcsTheme.spacing.chip),
    ) {
        Text(text = stringResource(label).uppercase())
    }
}

@Composable
private fun Summary(state: MissionUiState, unapplied: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(width = BORDER, color = colors.outline),
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.minTouchTarget)
                .padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip),
        ) {
            Text(
                text = state.name?.text ?: stringResource(R.string.mission_unnamed),
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                text = stringResource(R.string.mission_geofence, radiusText(state)),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            val failed = state.saveFailed && state.unsaved && !unapplied
            val status = when {
                unapplied -> R.string.mission_unapplied
                failed -> R.string.mission_save_failed
                state.unsaved -> R.string.mission_unsaved
                state.saved != null -> R.string.mission_saved
                else -> null
            }
            if (status != null) {
                Text(
                    text = stringResource(status),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) colors.error else colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SettingsFields(state: MissionUiState, settings: TypedSettings, actions: SettingsActions) {
    val focus = LocalFocusManager.current
    val apply = {
        focus.clearFocus()
        actions.onApply()
    }
    val nameRefused = SettingField.NAME in settings.refused
    val radiusRefused = SettingField.RADIUS in settings.refused
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        OutlinedTextField(
            value = settings.name ?: state.name?.text.orEmpty(),
            onValueChange = { actions.onTyping(SettingField.NAME, it) },
            modifier = Modifier.fillMaxWidth().inSightWhen(nameRefused),
            label = { Text(text = stringResource(R.string.mission_field_name)) },
            supportingText = if (nameRefused) {
                { Text(text = stringResource(R.string.mission_refused_name, RouteName.MAX_LENGTH)) }
            } else {
                null
            },
            isError = nameRefused,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { apply() }),
            singleLine = true,
        )
        NumberField(
            text = settings.radius ?: radiusText(state),
            onText = { actions.onTyping(SettingField.RADIUS, it) },
            label = R.string.mission_field_radius,
            onDone = apply,
            modifier = Modifier.fillMaxWidth().inSightWhen(radiusRefused && !nameRefused),
            error = stringResource(
                R.string.mission_refused_radius,
                RouteLimits.MAX_GEOFENCE_RADIUS_METRES.roundToInt(),
                RADIUS_DECIMALS,
            ).takeIf { radiusRefused },
        )
        OutlinedButton(
            onClick = apply,
            enabled = settings.unapplied,
            modifier = Modifier.fillMaxWidth().heightIn(min = GcsTheme.sizes.button),
        ) {
            Text(text = stringResource(R.string.mission_apply).uppercase())
        }
    }
}

@Composable
private fun radiusText(state: MissionUiState): String =
    decimalText(state.route.geofenceRadiusMetres, RADIUS_DECIMALS, LocalConfiguration.current.locales[0])

private val BORDER = 1.dp
