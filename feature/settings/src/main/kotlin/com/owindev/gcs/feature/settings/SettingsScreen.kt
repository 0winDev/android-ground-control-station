package com.owindev.gcs.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.owindev.gcs.core.designsystem.layout.CompactHeight
import com.owindev.gcs.core.designsystem.layout.CompactWidth
import com.owindev.gcs.core.designsystem.theme.GcsCompact
import com.owindev.gcs.core.designsystem.theme.GcsTheme

/**
 * The app's settings: the Cursor on Target output (REQ-071), and the licences with their links. The map's own
 * attribution is plain text, so a stray tap in flight never opens a browser (ADR 0005, REQ-034). `:app` opens it only
 * while no live vehicle is armed, and leaves it on its own when one arms or an emergency is raised (ADR 0007).
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    cotViewModel: CotSettingsViewModel = hiltViewModel(),
) {
    val cot by cotViewModel.state.collectAsStateWithLifecycle()
    val actions = remember(cotViewModel) {
        CotActions(
            onTyping = cotViewModel::onTyping,
            onTurnOn = cotViewModel::onTurnOn,
            onTurnOff = cotViewModel::onTurnOff,
        )
    }
    SettingsContent(cot = cot, typed = { cotViewModel.typed }, actions = actions, onBack = onBack, modifier = modifier)
}

@Composable
internal fun SettingsContent(
    cot: CotSettingsUiState,
    typed: () -> CotTyped,
    actions: CotActions,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        GcsCompact(enabled = maxWidth < CompactWidth || maxHeight < CompactHeight) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(
                    modifier = Modifier
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(all = GcsTheme.spacing.screen),
                    verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.content),
                ) {
                    Header(onBack = onBack)
                    CotSection(state = cot, typed = typed(), actions = actions)
                    Text(
                        text = stringResource(id = R.string.settings_licences).uppercase(),
                        modifier = Modifier.semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    LICENCES.forEach { LicenceEntry(licence = it) }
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
            Text(text = stringResource(id = R.string.settings_back).uppercase())
        }
        Text(
            text = stringResource(id = R.string.settings_title).uppercase(),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
        )
    }
}

@Composable
private fun LicenceEntry(licence: Licence) {
    val uriHandler = LocalUriHandler.current
    Column {
        Text(text = stringResource(id = licence.name), style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringResource(id = licence.terms),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(
            onClick = { uriHandler.openUri(licence.url) },
            modifier = Modifier.heightIn(min = GcsTheme.sizes.minTouchTarget),
        ) {
            Text(text = licence.url)
        }
    }
}
