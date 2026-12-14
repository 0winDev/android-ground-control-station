package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.owindev.gcs.core.designsystem.confirm.SlideToConfirm
import com.owindev.gcs.core.designsystem.sheet.BottomSheetDialog
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.designsystem.time.elapsedText
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.leavesUnknownMission

/** The upload's confirmation, or its progress and result (REQ-057). Closing it never stops an upload. */
@Composable
internal fun UploadSheetDialog(state: UploadUiState, actions: UploadActions) {
    val sheet = state.sheet ?: return
    BottomSheetDialog(onDismiss = actions.onClose) { UploadSheetContent(sheet, state.status, actions) }
}

@Composable
internal fun UploadSheetContent(sheet: UploadSheet, status: UploadStatus?, actions: UploadActions) {
    Column(
        modifier = Modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(all = GcsTheme.spacing.screen),
        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
    ) {
        when (sheet) {
            is UploadSheet.Offer -> Offer(sheet, actions)
            UploadSheet.Status -> if (status != null) Status(status, actions)
        }
        SheetButton(stringResource(R.string.mission_upload_close), onClick = actions.onClose)
    }
}

@Composable
private fun Offer(offer: UploadSheet.Offer, actions: UploadActions) {
    Title(stringResource(R.string.mission_upload_title))
    Column {
        Text(text = offer.name.text, style = MaterialTheme.typography.titleLarge)
        val count = offer.route.items.size
        Detail(pluralStringResource(R.plurals.mission_upload_items, count, count))
    }
    Line(stringResource(R.string.mission_upload_replaces))
    if (offer.unsaved) Line(stringResource(R.string.mission_upload_unsaved), GcsTheme.colors.caution)
    val key = offer.key
    if (key == null) {
        Line(stringResource(R.string.mission_upload_no_vehicle), GcsTheme.colors.caution)
    } else {
        SlideToConfirm(
            action = stringResource(R.string.mission_upload_action, offer.name.text),
            systemId = key.command.systemId.value,
            confirmKey = key,
            onConfirm = actions.onConfirm,
            disabledReason = offer.refusal?.words(offer.route, LocalConfiguration.current.locales[0])?.let {
                Words(R.string.mission_upload_not_now, listOf(it)).text(LocalResources.current)
            },
        )
    }
}

@Composable
private fun ColumnScope.Status(status: UploadStatus, actions: UploadActions) {
    val resources = LocalResources.current
    val locale = LocalConfiguration.current.locales[0]
    status.refused?.let { refused ->
        Title(stringResource(R.string.mission_upload_vehicle, refused.key.command.systemId.value))
        val reason = refused.reason.words(refused.key.route, locale)
        Line(
            Words(R.string.mission_upload_not_sent, listOf(reason)).text(resources),
            GcsTheme.colors.caution,
            announced = true,
        )
    }
    when (val upload = status.upload) {
        null -> Unit

        is UploadState.Running -> {
            Title(stringResource(R.string.mission_upload_vehicle, upload.key.systemId.value))
            // Item by item, TalkBack would never end: it reads the line when the operator does.
            Line(upload.progress.words().text(resources), announced = upload.progress !is UploadProgress.Item)
            if (upload.progress.canStop) {
                SheetButton(stringResource(R.string.mission_upload_stop), onClick = actions.onStop)
            }
        }

        is UploadState.Ended -> {
            Title(stringResource(R.string.mission_upload_vehicle, upload.key.systemId.value))
            Result(upload, announced = true)
            if (status.otherConnection) Line(stringResource(R.string.mission_upload_other_connection))
            status.readBack?.let { Line(it.text(resources), announced = true) }
            status.readAge?.let { Detail(stringResource(R.string.mission_read_age, elapsedText(it))) }
            upload.earlier.forEach { earlier ->
                Title(stringResource(R.string.mission_upload_earlier, earlier.key.systemId.value))
                Result(earlier)
            }
        }
    }
    if (status.otherRoute) Line(stringResource(R.string.mission_upload_other_route), GcsTheme.colors.caution)
    // The warning of an unknown mission is not the operator's to remove: a later upload ends it.
    if (status.upload !is UploadState.Running && !status.warns) {
        SheetButton(stringResource(R.string.mission_upload_dismiss), onClick = { actions.onDismiss(status) })
    }
}

/** The warning that the vehicle must not fly comes last in the words and in their colour. */
@Composable
private fun Result(ended: UploadState.Ended, announced: Boolean = false) {
    val color = ended.result.color()
    ended.result.words(ended.route, LocalConfiguration.current.locales[0]).forEachIndexed { index, words ->
        val warned = index == 0 || ended.result.leavesUnknownMission
        Line(
            words.text(LocalResources.current),
            if (warned) color else MaterialTheme.colorScheme.onSurface,
            announced = announced,
        )
    }
}

/** Once it failed there is nothing left to stop: the clear goes on. */
private val UploadProgress.canStop: Boolean
    get() = this == UploadProgress.Starting || this is UploadProgress.Item

@Composable
private fun Title(text: String) = Text(text = text, style = MaterialTheme.typography.headlineMedium)

@Composable
private fun Detail(text: String) = Text(
    text = text,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun Line(text: String, color: Color = MaterialTheme.colorScheme.onSurface, announced: Boolean = false) = Text(
    text = text,
    modifier = if (announced) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    color = color,
    style = MaterialTheme.typography.bodyLarge,
)

@Composable
private fun SheetButton(text: String, onClick: () -> Unit) = OutlinedButton(
    onClick = onClick,
    modifier = Modifier.fillMaxWidth().heightIn(min = GcsTheme.sizes.button),
) {
    Text(text = text.uppercase())
}
