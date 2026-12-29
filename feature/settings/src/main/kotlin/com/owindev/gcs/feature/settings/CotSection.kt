package com.owindev.gcs.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.owindev.gcs.core.designsystem.R as DesignSystemR
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotStopReason

/** The Cursor on Target output's switch, what it does now, and its fields, each with why it was refused (REQ-071). */
@Composable
internal fun CotSection(state: CotSettingsUiState, typed: CotTyped, actions: CotActions) {
    val focus = LocalFocusManager.current
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content)) {
        Text(
            text = stringResource(id = R.string.settings_cot).uppercase(),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            text = stringResource(id = R.string.settings_cot_what),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = GcsTheme.sizes.button)
                .toggleable(value = state.on, role = Role.Switch) { on ->
                    // The keyboard would hide the refusals under the fields.
                    focus.clearFocus()
                    if (on) actions.onTurnOn() else actions.onTurnOff()
                },
            horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(id = R.string.settings_cot_switch),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            Switch(checked = state.on, onCheckedChange = null)
        }
        StatusText(output = state.output)
        if (state.notKept) Warning(text = R.string.settings_cot_not_kept)
        Fields(state = state, typed = typed, onTyping = actions.onTyping)
    }
}

@Composable
private fun StatusText(output: CotOutputState) {
    when (output) {
        CotOutputState.Off -> Plain(text = R.string.settings_cot_off)

        CotOutputState.Sending -> Plain(text = R.string.settings_cot_sending)

        CotOutputState.WaitingForPosition -> Plain(text = R.string.settings_cot_waiting)

        CotOutputState.NotSent -> Warning(text = R.string.settings_cot_not_sent)

        is CotOutputState.Stopped -> Warning(
            text = when (output.reason) {
                CotStopReason.VEHICLE_ADDRESS -> R.string.settings_cot_stopped_vehicle_address
                CotStopReason.UNEXPECTED_ERROR -> R.string.settings_cot_stopped_error
            },
        )
    }
}

@Composable
private fun Fields(state: CotSettingsUiState, typed: CotTyped, onTyping: (CotField, text: String) -> Unit) {
    CotField.entries.forEach { field ->
        val error = errorOf(state.refused.firstOrNull { it in field.shows })
        OutlinedTextField(
            value = typed.texts.getValue(field),
            onValueChange = { onTyping(field, it) },
            modifier = Modifier.fillMaxWidth(),
            enabled = !state.on,
            label = { Text(text = stringResource(id = field.label)) },
            supportingText = error?.let {
                { Text(text = it, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            },
            isError = error != null,
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = field.keyboard,
                imeAction = ImeAction.Done,
            ),
            singleLine = true,
        )
    }
}

private val CotField.label: Int
    get() = when (this) {
        CotField.ADDRESS -> R.string.settings_cot_address
        CotField.PORT -> R.string.settings_cot_port
        CotField.CALLSIGN -> R.string.settings_cot_callsign
    }

// An address needs a full stop, which the decimal keyboard lacks in Spanish.
private val CotField.keyboard: KeyboardType
    get() = when (this) {
        CotField.ADDRESS -> KeyboardType.Uri
        CotField.PORT -> KeyboardType.Number
        CotField.CALLSIGN -> KeyboardType.Text
    }

@Composable
private fun errorOf(refusal: CotRefusal?): String? = when (refusal) {
    null -> null
    CotRefusal.ADDRESS -> stringResource(id = R.string.settings_cot_refused_address)
    CotRefusal.VEHICLE_ADDRESS -> stringResource(id = R.string.settings_cot_refused_vehicle)
    CotRefusal.PORT -> stringResource(id = R.string.settings_cot_refused_port)
    CotRefusal.CALLSIGN -> stringResource(id = R.string.settings_cot_refused_callsign, CotCallsign.MAX_LENGTH)
}

@Composable
private fun Plain(@StringRes text: Int) {
    Text(text = stringResource(id = text), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun Warning(@StringRes text: Int) {
    Row(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
    ) {
        // Decorative: the text next to it carries the warning.
        Icon(
            painter = painterResource(id = DesignSystemR.drawable.ic_warning),
            contentDescription = null,
            tint = GcsTheme.colors.caution,
        )
        Text(
            text = stringResource(id = text),
            style = MaterialTheme.typography.titleMedium,
            color = GcsTheme.colors.caution,
        )
    }
}
