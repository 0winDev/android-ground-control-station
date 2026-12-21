package com.owindev.gcs.feature.hud

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme

/** Opens another screen; `:app` offers it only while the operator may leave the flight screen (ADR 0007). */
@Composable
private fun ScreenButton(@StringRes label: Int, @StringRes opens: Int, onClick: () -> Unit) {
    val description = stringResource(id = opens)
    Surface(
        onClick = onClick,
        modifier = Modifier
            .heightIn(min = GcsTheme.sizes.minTouchTarget)
            .semantics { contentDescription = description },
        shape = ChipShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline),
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = GcsTheme.spacing.chipPadding,
                vertical = GcsTheme.spacing.chipPadding / 2,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(id = label).uppercase(),
                style = MaterialTheme.typography.titleMedium,
            )
        }
    }
}

/** The buttons that open another screen, each only while the operator may look away from the vehicle. */
@Composable
internal fun ScreenButtons(
    onOpenRecordings: (() -> Unit)?,
    onOpenMission: (() -> Unit)?,
    onOpenSigningKey: (() -> Unit)?,
    onOpenSettings: (() -> Unit)?,
) {
    onOpenRecordings?.let { ScreenButton(R.string.hud_recordings, R.string.hud_recordings_open, onClick = it) }
    onOpenMission?.let { ScreenButton(R.string.hud_mission, R.string.hud_mission_open, onClick = it) }
    onOpenSigningKey?.let { ScreenButton(R.string.hud_key_screen, R.string.hud_key_screen_open, onClick = it) }
    onOpenSettings?.let { ScreenButton(R.string.hud_settings, R.string.hud_settings_open, onClick = it) }
}
