package com.owindev.gcs.feature.hud

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.upload.UploadProgress

/**
 * The vehicles not to fly in AUTO (REQ-057). [short] with the link lost: nothing can be uploaded then, and on a phone a
 * second line would cover the vehicle's last position. During a [replay] it says it is not the recorded vehicle's.
 */
@Composable
internal fun IncompleteMissionLine(notice: UploadNotice, short: Boolean, replay: Boolean) {
    if (notice.incompleteOn.isNotEmpty()) {
        val warning = incompleteText(systemIds = notice.incompleteOn, short = short)
        RouteCaution(
            text = if (replay) stringResource(id = R.string.hud_upload_not_replay, warning) else warning,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            slim = short,
        )
    }
}

/** The running upload, or that the last one did not complete (REQ-057). */
@Composable
internal fun UploadStatusLine(notice: UploadNotice) {
    notice.running?.let { PlainLine(text = uploadText(it)) }
    notice.notCompletedOn?.let { PlainLine(text = stringResource(id = R.string.hud_upload_not_completed, it)) }
}

/** What asks nothing of the operator, on the HUD's plain colours. */
@Composable
internal fun PlainLine(text: String) {
    Surface(shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun incompleteText(systemIds: List<Int>, short: Boolean): String {
    val systems = systemIds.joinToString()
    return if (short) {
        stringResource(id = R.string.hud_upload_incomplete_short, systems)
    } else {
        pluralStringResource(id = R.plurals.hud_upload_incomplete, count = systemIds.size, systems)
    }
}

@Composable
private fun uploadText(upload: RunningUpload): String = when (val progress = upload.progress) {
    UploadProgress.Starting -> stringResource(id = R.string.hud_upload_starting, upload.systemId)

    is UploadProgress.Item ->
        stringResource(id = R.string.hud_upload_item, upload.systemId, progress.number, progress.count)

    UploadProgress.Stopping -> stringResource(id = R.string.hud_upload_stopping, upload.systemId)

    UploadProgress.Clearing -> stringResource(id = R.string.hud_upload_clearing, upload.systemId)
}
