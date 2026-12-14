package com.owindev.gcs.feature.mission

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.leavesUnknownMission
import java.util.Locale

/** The upload in the editor, always in sight: how it goes or ended. A tap opens the rest. */
@Composable
internal fun UploadLine(status: UploadStatus, onClick: () -> Unit) {
    val resources = LocalResources.current
    val lines = status.lines(LocalConfiguration.current.locales[0])
    val upload = status.upload
    val color = when {
        status.warns -> MaterialTheme.colorScheme.error
        status.refused != null || status.otherRoute -> GcsTheme.colors.caution
        upload is UploadState.Ended -> upload.result.color()
        else -> MaterialTheme.colorScheme.onSurface
    }
    val details = stringResource(R.string.mission_upload_details)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(width = BORDER, color = color),
    ) {
        Column(
            modifier = Modifier
                .heightIn(min = GcsTheme.sizes.minTouchTarget)
                .padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip)
                .semantics { if (upload !is UploadState.Running) liveRegion = LiveRegionMode.Polite },
        ) {
            lines.forEach {
                Text(text = it.text(resources), color = color, style = MaterialTheme.typography.bodyMedium)
            }
            Text(
                text = details,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** What happened and, over anything else, which vehicles not to fly with what they may hold. */
internal fun UploadStatus.lines(locale: Locale): List<Words> = listOfNotNull(
    refused?.let { Words(R.string.mission_upload_not_sent, listOf(it.reason.words(it.key.route, locale))) },
    when (upload) {
        is UploadState.Running -> upload.progress.words()
        is UploadState.Ended -> upload.result.words(upload.route, locale).first()
        null -> null
    },
    Words(R.string.mission_upload_other_route).takeIf { otherRoute && !warns },
) + unresolved.map { Words(R.string.mission_upload_do_not_fly_vehicle, listOf(it.key.systemId.value)) }

@Composable
internal fun UploadResult.color(): Color = when {
    this == UploadResult.Accepted -> GcsTheme.colors.nominal
    leavesUnknownMission -> MaterialTheme.colorScheme.error
    else -> GcsTheme.colors.caution
}

internal fun UploadProgress.words(): Words = when (this) {
    UploadProgress.Starting -> Words(R.string.mission_upload_starting)
    is UploadProgress.Item -> Words(R.string.mission_upload_item, listOf(number, count))
    UploadProgress.Stopping -> Words(R.string.mission_upload_stopping)
    UploadProgress.Clearing -> Words(R.string.mission_upload_clearing)
}

private val BORDER = 1.dp
