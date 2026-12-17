package com.owindev.gcs.feature.hud

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.owindev.gcs.core.designsystem.R as DesignSystemR
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus

/** Whether the link is signed, always in sight and in words (REQ-068). No padlock: signed is not private nor safe. */
@Composable
internal fun SigningChip(status: LinkSecurityStatus, compact: Boolean) {
    val plain = MaterialTheme.colorScheme.onSurface
    val (text, icon, color) = when (status) {
        LinkSecurityStatus.UNKNOWN -> Triple(R.string.hud_no_value, null, plain)

        LinkSecurityStatus.UNSIGNED -> Triple(R.string.hud_signing_unsigned, DesignSystemR.drawable.ic_info, plain)

        LinkSecurityStatus.SIGNED_NOT_VERIFIED ->
            Triple(R.string.hud_signing_not_verified, DesignSystemR.drawable.ic_info, GcsTheme.colors.advisory)

        LinkSecurityStatus.SIGNED ->
            Triple(R.string.hud_signing_signed, DesignSystemR.drawable.ic_check_circle, GcsTheme.colors.nominal)

        LinkSecurityStatus.NOTHING_VERIFIED ->
            Triple(R.string.hud_signing_nothing_verified, DesignSystemR.drawable.ic_warning, GcsTheme.colors.caution)

        LinkSecurityStatus.KEY_UNREADABLE ->
            Triple(R.string.hud_signing_key_unreadable, DesignSystemR.drawable.ic_warning, GcsTheme.colors.caution)
    }
    StatusChip(
        label = stringResource(id = R.string.hud_signing_label),
        value = stringResource(id = text),
        valueColor = color,
        compact = compact,
        icon = icon,
    )
}

/** [lines] in order, each with its level's icon; [slim] with the link lost, when the room is the emergency's. */
@Composable
internal fun SecurityLines(lines: List<SecurityLine>, slim: Boolean = false) {
    lines.forEach { line ->
        LevelLine(
            text = stringResource(id = line.text),
            level = line.level,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            slim = slim,
        )
    }
}
