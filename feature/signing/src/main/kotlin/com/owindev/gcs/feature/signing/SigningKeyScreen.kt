package com.owindev.gcs.feature.signing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.owindev.gcs.core.designsystem.confirm.SlideToConfirm
import com.owindev.gcs.core.designsystem.layout.CompactHeight
import com.owindev.gcs.core.designsystem.layout.CompactWidth
import com.owindev.gcs.core.designsystem.theme.GcsCompact
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.signing.KeyChangeVerdict
import com.owindev.gcs.core.domain.signing.SigningKeyState

/**
 * The link's signing key (REQ-065, REQ-067): where it stands, and slides that make, change and remove it. A key made
 * shows its text once, with the steps to enter it in the vehicle by USB. The app never sends it. `:app` opens it only
 * while no live vehicle is armed, keeps it out of screenshots, and leaves it on its own when one arms (ADR 0007).
 */
@Composable
fun SigningKeyScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SigningKeyViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val keyText by viewModel.keyText.collectAsStateWithLifecycle()
    SigningKeyContent(
        state = state,
        keyText = keyText,
        actions = SigningKeyActions(
            onBack = onBack,
            onChange = viewModel::onChange,
            onCopy = viewModel::onCopy,
            onTextDone = viewModel::onTextDone,
        ),
        modifier = modifier,
    )
}

internal class SigningKeyActions(
    val onBack: () -> Unit,
    val onChange: (KeyAction, KeyChangeKey) -> Unit,
    val onCopy: () -> Unit,
    val onTextDone: () -> Unit,
)

@Composable
internal fun SigningKeyContent(
    state: SigningKeyUiState,
    keyText: KeyText?,
    actions: SigningKeyActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        GcsCompact(enabled = maxWidth < CompactWidth || maxHeight < CompactHeight) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(all = GcsTheme.spacing.screen),
                    verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                ) {
                    Header(onBack = actions.onBack)
                    KeyStatus(state)
                    if (keyText != null) {
                        KeyTextCard(
                            keyText = keyText,
                            copy = state.copy,
                            onCopy = actions.onCopy,
                            onDone = actions.onTextDone,
                        )
                        EntrySteps()
                    } else if (state.key.hasNew && state.changing != KeyAction.MAKE) {
                        Line(stringResource(R.string.signing_text_gone), GcsTheme.colors.caution)
                    }
                    state.failed?.let { failed ->
                        val text = when (failed) {
                            KeyAction.MAKE -> R.string.signing_make_failed
                            else -> R.string.signing_change_failed
                        }
                        Line(stringResource(text), GcsTheme.colors.caution, announced = true)
                    }
                    KeyChanges(state, onChange = actions.onChange)
                }
            }
        }
    }
}

@Composable
private fun Header(onBack: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onBack, modifier = Modifier.heightIn(min = GcsTheme.sizes.button)) {
            Text(text = stringResource(R.string.signing_back).uppercase())
        }
        Text(
            text = stringResource(R.string.signing_title).uppercase(),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

@Composable
private fun KeyStatus(state: SigningKeyUiState) {
    val unreadable = state.key == SigningKeyState.UNREADABLE || state.key == SigningKeyState.UNREADABLE_NEW_WAITING
    Column(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
    ) {
        Text(
            text = stringResource(state.key.title),
            style = MaterialTheme.typography.titleLarge,
            color = if (unreadable) GcsTheme.colors.caution else MaterialTheme.colorScheme.onSurface,
        )
        state.key.body?.let { Line(stringResource(it)) }
        if (state.readingSlowly) Line(stringResource(R.string.signing_status_loading_slow), GcsTheme.colors.caution)
        if (state.key.hasNew) Line(stringResource(R.string.signing_waiting_restart))
    }
}

/** The vehicle must be checked by hand when the app cannot tell whether it is armed (ADR 0012). */
@Composable
private fun KeyChanges(state: SigningKeyUiState, onChange: (KeyAction, KeyChangeKey) -> Unit) {
    if (state.verdict == KeyChangeVerdict.CANNOT_TELL && state.offers(KeyAction.MAKE)) {
        Line(stringResource(R.string.signing_cannot_tell))
    }
    if (state.offers(KeyAction.MAKE)) {
        val makes = when (state.key) {
            SigningKeyState.ACTIVE -> R.string.signing_change
            SigningKeyState.NONE, SigningKeyState.UNREADABLE -> R.string.signing_make
            else -> R.string.signing_make_another
        }
        KeyChangeSlide(KeyAction.MAKE, stringResource(makes), state, onChange)
    }
    if (state.offers(KeyAction.CANCEL_NEW)) {
        Line(stringResource(R.string.signing_cancel_caution))
        KeyChangeSlide(KeyAction.CANCEL_NEW, stringResource(R.string.signing_cancel), state, onChange)
    }
    if (state.offers(KeyAction.REMOVE)) {
        Line(stringResource(R.string.signing_remove_caution), GcsTheme.colors.caution)
        KeyChangeSlide(KeyAction.REMOVE, stringResource(R.string.signing_remove), state, onChange)
    }
}

@Composable
private fun KeyChangeSlide(
    action: KeyAction,
    named: String,
    state: SigningKeyUiState,
    onChange: (KeyAction, KeyChangeKey) -> Unit,
) {
    SlideToConfirm(
        action = if (state.verdict == KeyChangeVerdict.CANNOT_TELL) {
            stringResource(R.string.signing_on_ground, named)
        } else {
            named
        },
        systemId = null,
        confirmKey = state.confirmKey,
        onConfirm = { onChange(action, it) },
        disabledReason = when {
            state.verdict == KeyChangeVerdict.VEHICLE_ARMED -> stringResource(R.string.signing_refused_armed)
            state.verdict == KeyChangeVerdict.TRANSFER_RUNNING -> stringResource(R.string.signing_refused_transfer)
            state.verdict == KeyChangeVerdict.COMMAND_RUNNING -> stringResource(R.string.signing_refused_command)
            state.changing != null -> stringResource(R.string.signing_changing)
            else -> null
        },
    )
}

@Composable
internal fun Line(text: String, color: Color = Color.Unspecified, announced: Boolean = false) {
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (announced) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        style = MaterialTheme.typography.bodyLarge,
        color = color,
    )
}

private val SigningKeyState.title: Int
    get() = when (this) {
        SigningKeyState.LOADING -> R.string.signing_status_loading
        SigningKeyState.NONE -> R.string.signing_status_none
        SigningKeyState.WAITING -> R.string.signing_status_waiting
        SigningKeyState.ACTIVE -> R.string.signing_status_active
        SigningKeyState.ACTIVE_NEW_WAITING -> R.string.signing_status_active_new_waiting
        SigningKeyState.UNREADABLE -> R.string.signing_status_unreadable
        SigningKeyState.UNREADABLE_NEW_WAITING -> R.string.signing_status_unreadable_new_waiting
    }

private val SigningKeyState.body: Int?
    get() = when (this) {
        SigningKeyState.LOADING -> null
        SigningKeyState.NONE -> R.string.signing_status_none_body
        SigningKeyState.WAITING -> R.string.signing_status_waiting_body
        SigningKeyState.ACTIVE -> R.string.signing_status_active_body
        SigningKeyState.ACTIVE_NEW_WAITING -> R.string.signing_status_active_new_waiting_body
        SigningKeyState.UNREADABLE -> R.string.signing_status_unreadable_body
        SigningKeyState.UNREADABLE_NEW_WAITING -> R.string.signing_status_unreadable_new_waiting_body
    }
