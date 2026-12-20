package com.owindev.gcs.feature.hud

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.R as DesignSystemR
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.designsystem.time.elapsedText

/**
 * The active vehicle's link loss (REQ-017): an emergency banner across the top of the map, the largest and first
 * thing on screen, with the time without signal and the last known state. Under it the HUD greys the last data and
 * the map the vehicle where it was last reported, each with its age, so nothing reads as current. When [compact] (a
 * phone) the icon sits on the title's line and the lines under it are a step smaller, so the banner leaves room for
 * the last data; the title stays the largest text on screen.
 */
@Composable
internal fun EmergencyBanner(state: HudUiState.LinkLost, compact: Boolean = false) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            // Announced by TalkBack as soon as it appears, interrupting whatever was being read.
            .semantics { liveRegion = LiveRegionMode.Assertive },
        shape = ChipShape,
        color = GcsTheme.colors.emergencyContainer,
        border = BorderStroke(width = EmergencyBorder, color = GcsTheme.colors.emergency),
    ) {
        if (compact) {
            Column(
                modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
            ) {
                if (state.recorded) RecordedTag()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LinkLostIcon(size = CompactIcon)
                    LinkLostTitle()
                }
                LinkLostDetails(
                    state = state,
                    sinceStyle = GcsTheme.telemetryTypography.value,
                    lastKnownStyle = MaterialTheme.typography.titleMedium,
                )
            }
        } else {
            Row(
                modifier = Modifier.padding(all = GcsTheme.spacing.screen),
                horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.screen),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinkLostIcon(size = GcsTheme.spacing.largeIcon)
                Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
                    if (state.recorded) RecordedTag()
                    LinkLostTitle()
                    LinkLostDetails(
                        state = state,
                        sinceStyle = GcsTheme.telemetryTypography.valueLarge,
                        lastKnownStyle = MaterialTheme.typography.titleLarge,
                    )
                }
            }
        }
    }
}

/** Decorative: the title right beside it says the same in words. */
@Composable
private fun LinkLostIcon(size: Dp) {
    Icon(
        painter = painterResource(id = DesignSystemR.drawable.ic_link_lost),
        contentDescription = null,
        tint = GcsTheme.colors.emergency,
        modifier = Modifier.size(size),
    )
}

@Composable
private fun LinkLostTitle() {
    Text(
        text = stringResource(id = R.string.hud_link_lost_title).uppercase(),
        style = MaterialTheme.typography.displayMedium,
        color = GcsTheme.colors.onEmergencyContainer,
    )
}

@Composable
private fun LinkLostDetails(state: HudUiState.LinkLost, sinceStyle: TextStyle, lastKnownStyle: TextStyle) {
    val lastKnown = state.lastKnown
    Column(verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
        Text(
            text = stringResource(id = R.string.hud_link_lost_since, elapsedText(state.sinceLastHeartbeat)),
            style = sinceStyle,
            color = GcsTheme.colors.onEmergencyContainer,
        )
        Text(
            text = listOf(
                stringResource(id = R.string.hud_last_known),
                stringResource(id = R.string.hud_system, lastKnown.systemId),
                flightModeText(lastKnown.flightMode),
                armedText(lastKnown.armed),
            ).joinToString(separator = " · ").uppercase(),
            style = lastKnownStyle,
            color = GcsTheme.colors.onEmergencyContainer,
        )
        state.localFault?.let { fault -> LocalFaultText(fault = fault, style = lastKnownStyle) }
    }
}

/** Says the fault is on this device, so the operator does not look for it on the vehicle. */
@Composable
private fun LocalFaultText(fault: LocalLinkFault, style: TextStyle) {
    Text(
        text = when (fault) {
            is LocalLinkFault.PortUnavailable -> stringResource(id = R.string.hud_local_fault_port, fault.port)

            is LocalLinkFault.PortUnavailableRetrying ->
                stringResource(id = R.string.hud_local_fault_port_retrying, fault.port)

            LocalLinkFault.Failed -> stringResource(id = R.string.hud_local_fault_failed)

            LocalLinkFault.LocalNetworkDenied -> stringResource(id = R.string.hud_local_fault_local_network)

            LocalLinkFault.Unstable -> stringResource(id = R.string.hud_local_fault_unstable)
        },
        style = style,
        color = GcsTheme.colors.onEmergencyContainer,
        textAlign = TextAlign.Center,
    )
}

/** Other system IDs on the link: shown so the operator knows, never merged into the active vehicle (REQ-020). */
@Composable
internal fun OtherVehiclesBanner(systemIds: List<Int>) {
    if (systemIds.isEmpty()) return
    CautionBanner(
        text = pluralStringResource(
            id = R.plurals.hud_other_vehicles,
            count = systemIds.size,
            systemIds.joinToString(separator = ", "),
        ),
    )
}

/** The link failed and is receiving again, but may fail again: the vehicle is still shown as usual. */
@Composable
internal fun UnstableLinkBanner(linkUnstable: Boolean) {
    if (linkUnstable) CautionBanner(text = stringResource(id = R.string.hud_link_unstable))
}

/** The vehicle may not be hearing this GCS (REQ-045): "may", since only the device's side can be observed. */
@Composable
internal fun UplinkBanner(doubt: UplinkDoubt?) {
    when (doubt) {
        UplinkDoubt.SendsFailing -> CautionBanner(text = stringResource(id = R.string.hud_uplink_sends_failing))

        is UplinkDoubt.CommandUnanswered -> CautionBanner(
            text = stringResource(id = R.string.hud_uplink_command_unanswered, elapsedText(doubt.since)),
        )

        null -> Unit
    }
}

/** A caution with an icon and text, never color alone. */
@Composable
private fun CautionBanner(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = ChipShape,
        color = GcsTheme.colors.caution,
        contentColor = GcsTheme.colors.onCaution,
    ) {
        Row(
            modifier = Modifier.padding(all = GcsTheme.spacing.chipPadding),
            horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Decorative: the text next to it carries the warning.
            Icon(painter = painterResource(id = DesignSystemR.drawable.ic_warning), contentDescription = null)
            Text(text = text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private val EmergencyBorder = 2.dp

private val CompactIcon = 28.dp
