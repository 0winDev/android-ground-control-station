package com.owindev.gcs.feature.signing

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.owindev.gcs.core.designsystem.theme.GcsTheme

/**
 * The key's text in its groups, each read by TalkBack one character at a time, and the hyphens between them, which
 * are part of the key. It goes on the clipboard only when the operator asks.
 */
@Composable
internal fun KeyTextCard(keyText: KeyText, copy: KeyCopy, onCopy: () -> Unit, onDone: () -> Unit) {
    val groups = keyText.groups
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(width = 1.dp, color = MaterialTheme.colorScheme.outline),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(all = GcsTheme.spacing.content),
            verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
        ) {
            Line(stringResource(R.string.signing_text_exact, groups.size, groups.first().length))
            FlowRow(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
                groups.forEachIndexed { index, group ->
                    val spelled = group.toList().joinToString(separator = " ")
                    val description = stringResource(R.string.signing_text_group, index + 1, groups.size, spelled)
                    Text(
                        text = if (index < groups.lastIndex) "$group-" else group,
                        modifier = Modifier.semantics { contentDescription = description },
                        style = GcsTheme.telemetryTypography.value.copy(fontSize = KeyTextSize),
                    )
                }
            }
            Line(stringResource(R.string.signing_text_once))
            when (copy) {
                KeyCopy.NONE -> Unit
                KeyCopy.EMPTIED_LATER -> Line(stringResource(R.string.signing_text_copied), announced = true)
                KeyCopy.KEPT -> Line(stringResource(R.string.signing_text_copied_kept), GcsTheme.colors.caution, true)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content)) {
                Button(onClick = onDone, modifier = Modifier.heightIn(min = GcsTheme.sizes.button)) {
                    Text(text = stringResource(R.string.signing_text_done).uppercase())
                }
                OutlinedButton(onClick = onCopy, modifier = Modifier.heightIn(min = GcsTheme.sizes.button)) {
                    Text(text = stringResource(R.string.signing_text_copy).uppercase())
                }
            }
        }
    }
}

/** Mission Planner first: QGroundControl 5.0.8 may send an all-zero key on a link it takes as secure (ADR 0012). */
@Composable
internal fun EntrySteps() {
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        StepsTitle(stringResource(R.string.signing_steps_mission_planner))
        Line(stringResource(R.string.signing_steps_mission_planner_body))
        StepsTitle(stringResource(R.string.signing_steps_qgc))
        Line(stringResource(R.string.signing_steps_qgc_body))
        Line(stringResource(R.string.signing_steps_qgc_caution), GcsTheme.colors.caution)
        Line(stringResource(R.string.signing_steps_after))
    }
}

@Composable
private fun StepsTitle(text: String) {
    Text(text = text, modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

private val KeyTextSize = 22.sp
