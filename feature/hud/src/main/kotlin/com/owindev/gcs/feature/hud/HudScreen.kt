package com.owindev.gcs.feature.hud

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.owindev.gcs.core.designsystem.layout.CompactHeight
import com.owindev.gcs.core.designsystem.layout.CompactWidth
import com.owindev.gcs.core.designsystem.theme.GcsCompact
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.background.BackgroundLinkWarning
import com.owindev.gcs.core.domain.signing.LinkSecurity

/**
 * The HUD in the theme's palette, with the operator's switch between night and day ([onToggleTheme], REQ-030), laid
 * over the [map], which it tells the part of it its content covers. During a replay its banner is above everything
 * (REQ-037). [onOpenRecordings] opens the recordings, [onOpenMission] the route editor, [onOpenSigningKey] the link's
 * key and [onOpenSettings] the settings, each `null` while the operator must stay here (ADR 0007).
 */
@Composable
fun HudScreen(
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRecordings: (() -> Unit)? = null,
    onOpenMission: (() -> Unit)? = null,
    onOpenSigningKey: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    map: @Composable (insets: PaddingValues) -> Unit = {},
    viewModel: HudViewModel = hiltViewModel(),
    replayViewModel: ReplayViewModel = hiltViewModel(),
    backgroundViewModel: BackgroundWarningsViewModel = hiltViewModel(),
    commandsViewModel: HudCommandsViewModel = hiltViewModel(),
    routeViewModel: HudRouteViewModel = hiltViewModel(),
    flightRouteViewModel: HudFlightRouteViewModel = hiltViewModel(),
    uploadViewModel: HudUploadViewModel = hiltViewModel(),
    securityViewModel: LinkSecurityViewModel = hiltViewModel(),
    localNetworkViewModel: LocalNetworkViewModel = hiltViewModel(),
    cotViewModel: HudCotViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val onAllowLocalNetwork = rememberLocalNetworkRequest(
        denied = state is HudUiState.LocalNetworkDenied,
        viewModel = localNetworkViewModel,
    )
    val commands by commandsViewModel.state.collectAsStateWithLifecycle()
    val route by routeViewModel.state.collectAsStateWithLifecycle()
    val flightRoute by flightRouteViewModel.state.collectAsStateWithLifecycle()
    val upload by uploadViewModel.state.collectAsStateWithLifecycle()
    val replay by replayViewModel.banner.collectAsStateWithLifecycle()
    val backgroundWarnings by backgroundViewModel.warnings.collectAsStateWithLifecycle()
    val security by securityViewModel.security.collectAsStateWithLifecycle()
    val cot by cotViewModel.output.collectAsStateWithLifecycle()
    val context = LocalContext.current
    HudContent(
        state = state,
        onAcknowledgeAlert = viewModel::onAlertAcknowledged,
        modifier = modifier,
        onToggleTheme = onToggleTheme,
        onAllowLocalNetwork = onAllowLocalNetwork,
        replay = replay,
        replayControls = ReplayControls(
            onPause = replayViewModel::onPause,
            onResume = replayViewModel::onResume,
            onStop = replayViewModel::onStop,
        ),
        onOpenRecordings = onOpenRecordings,
        onOpenMission = onOpenMission,
        onOpenSigningKey = onOpenSigningKey,
        onOpenSettings = onOpenSettings,
        map = map,
        background = BackgroundWarnings(
            warnings = backgroundWarnings,
            onOpenSettings = {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    ),
                )
            },
        ),
        commands = commands,
        route = route,
        flightRoute = flightRoute,
        upload = upload,
        security = security,
        cot = cotLineOf(cot),
        commandActions = CommandActions(
            onRequest = commandsViewModel::onCommandRequested,
            onAltitudeChanged = commandsViewModel::onTakeOffAltitudeChanged,
            onConfirm = commandsViewModel::onCommandConfirmed,
            onCancel = commandsViewModel::onCommandCancelled,
            onDismissFeedback = commandsViewModel::onFeedbackDismissed,
            onDismissRefusal = commandsViewModel::onRefusalDismissed,
            onReviewRoute = routeViewModel::onReviewRequested,
            onConfirmRoute = routeViewModel::onConfirmed,
            onCancelRoute = routeViewModel::onCancelled,
            onAcknowledgeCaution = commandsViewModel::onCautionAcknowledged,
        ),
    )
}

/** The background link's warnings and the way to the settings that fix them. */
internal data class BackgroundWarnings(
    val warnings: Set<BackgroundLinkWarning> = emptySet(),
    val onOpenSettings: () -> Unit = {},
)

@Composable
internal fun HudContent(
    state: HudUiState,
    onAcknowledgeAlert: (occurrence: Long) -> Unit,
    modifier: Modifier = Modifier,
    onToggleTheme: () -> Unit = {},
    onAllowLocalNetwork: () -> Unit = {},
    replay: ReplayBanner? = null,
    replayControls: ReplayControls = ReplayControls(onPause = {}, onResume = {}, onStop = {}),
    onOpenRecordings: (() -> Unit)? = null,
    onOpenMission: (() -> Unit)? = null,
    onOpenSigningKey: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    map: @Composable (insets: PaddingValues) -> Unit = {},
    background: BackgroundWarnings = BackgroundWarnings(),
    commands: CommandsUiState = CommandsUiState(),
    route: RouteUiState = RouteUiState(),
    flightRoute: FlightRouteLine? = null,
    upload: UploadNotice = UploadNotice(),
    security: LinkSecurity = LinkSecurity.UNKNOWN,
    cot: CotLine? = null,
    commandActions: CommandActions = CommandActions(),
) {
    val signing = security.over(state, replaying = replay != null)
    val securityLines = securityLinesOf(signing, state)
    // Only for a vehicle heard live: never during a replay or while the link is lost, which outranks them (REQ-017).
    val commandBar = commands.bar.takeIf { state is HudUiState.Connected }
    if (commandBar != null) commands.sheet?.let { CommandSheetDialog(sheet = it, actions = commandActions) }
    if (commandBar != null) route.sheet?.let { RouteSheetDialog(sheet = it, actions = commandActions) }
    // Above the state's branches, so a list open when the link is lost stays open below the emergency; closed once no
    // message is kept (a new session, another vehicle), so it never opens by itself with the next one's first message.
    var messagesOpen by rememberSaveable { mutableStateOf(false) }
    val anyMessage = state.messages().kept.isNotEmpty()
    LaunchedEffect(anyMessage) { if (!anyMessage) messagesOpen = false }
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // A phone, upright or on its side: smaller type and spacing, and a status bar as short as it can be.
        val compact = maxWidth < CompactWidth || maxHeight < CompactHeight
        val sideMessages = SideMessages(
            open = messagesOpen,
            onToggle = { messagesOpen = !messagesOpen },
            compact = compact,
            // As HudOverMap stacks it: the map over the last data, which take the messages so the map keeps the vehicle.
            underLastData = maxWidth < CompactWidth,
        )
        GcsCompact(enabled = compact) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Box(
                        modifier = Modifier.padding(
                            horizontal = GcsTheme.spacing.screen,
                            vertical = GcsTheme.spacing.content,
                        ),
                    ) {
                        StatusBar(
                            state = state,
                            signing = signing.status,
                            onToggleTheme = onToggleTheme,
                            onOpenRecordings = onOpenRecordings,
                            onOpenMission = onOpenMission,
                            onOpenSigningKey = onOpenSigningKey,
                            onOpenSettings = onOpenSettings,
                            compact = compact,
                        )
                    }
                }
                // Above the alert banner and the link-lost emergency: a replay must never look like a live flight.
                replay?.let { ReplayBannerContent(banner = it, controls = replayControls) }
                // One map whatever the state, so the camera never jumps when the link is lost or comes back.
                HudOverMap(
                    map = map,
                    modifier = Modifier.weight(1f),
                    linkLost = state is HudUiState.LinkLost,
                    // Link lost changes the HUD at once, never animated in: it must not be missed or delayed.
                    header = { if (state is HudUiState.LinkLost) EmergencyBanner(state = state, compact = compact) },
                    start = { StartColumn(state, upload, securityLines, cot, sideMessages) },
                    side = {
                        SideColumn(
                            state = state,
                            onAcknowledgeAlert = onAcknowledgeAlert,
                            background = background,
                            flightRoute = flightRoute,
                            upload = upload,
                            security = securityLines,
                            cot = cot,
                            replaying = replay != null,
                            messages = sideMessages,
                            onAllowLocalNetwork = onAllowLocalNetwork,
                        )
                    },
                )
                // Under the map, never in a column that scrolls: RTL and land stay in sight whatever the alerts.
                commandBar?.let {
                    Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                        CommandArea(
                            bar = it,
                            feedback = commands.feedback,
                            actions = commandActions,
                            refusal = commands.refusal,
                            route = route.notice,
                            startOffer = commands.startOffer?.unlessFlying(flightRoute),
                        )
                    }
                }
                Surface(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                    Box(
                        modifier = Modifier.padding(vertical = GcsTheme.spacing.chip),
                        contentAlignment = Alignment.Center,
                    ) {
                        Disclaimer()
                    }
                }
            }
        }
    }
}

@Composable
private fun StartColumn(
    state: HudUiState,
    upload: UploadNotice,
    security: List<SecurityLine>,
    cot: CotLine?,
    messages: SideMessages,
) {
    when (state) {
        is HudUiState.Connected -> {
            // Not with the banners, which it would push off a phone. There it also goes under the telemetry: above, it
            // hides the values, and more height for the panel puts a banner over the vehicle.
            if (!messages.compact) CotOutputLine(line = cot)
            TelemetryPanelContent(panel = state.telemetry)
            if (messages.compact) CotOutputLine(line = cot)
            DatagramLine(port = state.port, datagramCount = state.datagramCount)
        }

        is HudUiState.LinkLost -> {
            // On a phone, above the last data so it needs no scroll; over the map it would hide the vehicle (REQ-017).
            if (messages.underLastData) {
                SecurityLines(lines = security, slim = true)
                UploadStatusLine(notice = upload)
            }
            TelemetryPanelContent(panel = state.lastData, lostFor = state.sinceLastHeartbeat)
            CotOutputLine(line = cot)
            // On a phone, under the last data: over the map they would hide the vehicle's last position (REQ-017).
            if (messages.underLastData) {
                MessagesSection(state.messages, messages.open, messages.onToggle, messages.compact)
            }
        }

        else -> Unit
    }
}

@Composable
private fun SideColumn(
    state: HudUiState,
    onAcknowledgeAlert: (occurrence: Long) -> Unit,
    background: BackgroundWarnings,
    flightRoute: FlightRouteLine?,
    upload: UploadNotice,
    security: List<SecurityLine>,
    cot: CotLine?,
    replaying: Boolean,
    messages: SideMessages,
    onAllowLocalNetwork: () -> Unit,
) {
    // In every state, with no vehicle heard as well: the mission one was left with does not go away (REQ-057).
    val uploadLines = @Composable {
        IncompleteMissionLine(notice = upload, short = state is HudUiState.LinkLost, replay = replaying)
        if (state !is HudUiState.LinkLost || !messages.underLastData) UploadStatusLine(notice = upload)
    }
    when (state) {
        is HudUiState.Connected -> {
            // The vehicle's own alerts first: the banners below are about this device and the link.
            AlertBannerContent(banner = state.alert, onAcknowledge = onAcknowledgeAlert)
            UplinkBanner(doubt = state.uplink)
            uploadLines()
            FlightRouteLines(line = flightRoute)
            // Below what stops a dangerous AUTO: anybody on the network can make a frame be rejected.
            SecurityLines(lines = security)
            UnstableLinkBanner(linkUnstable = state.linkUnstable)
            OtherVehiclesBanner(systemIds = state.otherVehicles)
            // Below the link's cautions: battery optimisation is every app's default and must not push them away.
            BackgroundLinkBanners(background.warnings, background.onOpenSettings)
            // The vehicle's own texts, last: they never replace or push away an alert or a caution (REQ-047).
            MessagesSection(state.messages, messages.open, messages.onToggle, messages.compact)
        }

        is HudUiState.WaitingForVehicle -> {
            UnstableLinkBanner(linkUnstable = state.linkUnstable)
            MessageCard(state = state, onAllowLocalNetwork = onAllowLocalNetwork)
            uploadLines()
            SecurityLines(lines = security)
            CotOutputLine(line = cot)
        }

        // The emergency is in the header above: the list opens here, under it, never over it (REQ-017).
        is HudUiState.LinkLost -> {
            uploadLines()
            if (!messages.underLastData) SecurityLines(lines = security, slim = true)
            OtherVehiclesBanner(systemIds = state.otherVehicles)
            if (!messages.underLastData) {
                MessagesSection(state.messages, messages.open, messages.onToggle, messages.compact)
            }
        }

        HudUiState.Starting -> {
            uploadLines()
            CotOutputLine(line = cot)
        }

        // Above the map with the banners, never in its middle, where a vehicle still heard is drawn.
        else -> {
            MessageCard(state = state, onAllowLocalNetwork = onAllowLocalNetwork)
            uploadLines()
            SecurityLines(lines = security)
            CotOutputLine(line = cot)
        }
    }
}

/**
 * Whether the vehicle's message list is [open], how to open or close it, whether the layout is [compact], and whether
 * with the link lost they go [underLastData], below the map, instead of under the emergency.
 */
private data class SideMessages(
    val open: Boolean,
    val onToggle: () -> Unit,
    val compact: Boolean,
    val underLastData: Boolean,
)

/** The vehicle's messages, only while one is heard or lost. */
private fun HudUiState.messages(): VehicleMessages = when (this) {
    is HudUiState.Connected -> messages
    is HudUiState.LinkLost -> messages
    else -> VehicleMessages()
}

@Composable
private fun MessageCard(state: HudUiState, onAllowLocalNetwork: () -> Unit) {
    Surface(shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        MainContent(
            state = state,
            onAllowLocalNetwork = onAllowLocalNetwork,
            modifier = Modifier.padding(all = GcsTheme.spacing.screen),
        )
    }
}

@Composable
private fun DatagramLine(port: Int?, datagramCount: Long) {
    val source = if (port == null) {
        stringResource(id = R.string.hud_playing_recording)
    } else {
        stringResource(id = R.string.hud_listening_on_port, port)
    }
    Surface(shape = ChipShape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Text(
            text = stringResource(id = R.string.hud_datagram_line, datagramCount, source),
            modifier = Modifier.padding(horizontal = GcsTheme.spacing.chipPadding, vertical = GcsTheme.spacing.chip),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun MainContent(state: HudUiState, onAllowLocalNetwork: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(
            space = GcsTheme.spacing.content,
            alignment = Alignment.CenterVertically,
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        when (state) {
            is HudUiState.WaitingForVehicle -> {
                Text(
                    text = stringResource(id = R.string.hud_waiting_for_vehicle),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                )
                DatagramCount(port = state.port, datagramCount = state.datagramCount)
            }

            is HudUiState.PortUnavailable -> Text(
                text = stringResource(id = R.string.hud_port_unavailable, state.port),
                style = MaterialTheme.typography.bodyLarge,
                color = GcsTheme.colors.caution,
                textAlign = TextAlign.Center,
            )

            is HudUiState.PortUnavailableRetrying -> Text(
                text = stringResource(id = R.string.hud_port_unavailable_retrying, state.port),
                style = MaterialTheme.typography.bodyLarge,
                color = GcsTheme.colors.caution,
                textAlign = TextAlign.Center,
            )

            is HudUiState.LocalNetworkDenied -> {
                Text(
                    text = stringResource(id = R.string.hud_local_network_denied, state.port),
                    style = MaterialTheme.typography.bodyLarge,
                    color = GcsTheme.colors.caution,
                    textAlign = TextAlign.Center,
                )
                OutlinedButton(
                    onClick = onAllowLocalNetwork,
                    modifier = Modifier.heightIn(min = GcsTheme.sizes.button),
                ) {
                    Text(text = stringResource(id = R.string.hud_local_network_allow).uppercase())
                }
            }

            HudUiState.LinkError -> Text(
                text = stringResource(id = R.string.hud_link_error),
                style = MaterialTheme.typography.bodyLarge,
                color = GcsTheme.colors.emergency,
                textAlign = TextAlign.Center,
            )

            HudUiState.ReplayUnreadable -> Text(
                text = stringResource(id = R.string.hud_replay_unreadable),
                style = MaterialTheme.typography.bodyLarge,
                color = GcsTheme.colors.emergency,
                textAlign = TextAlign.Center,
            )

            HudUiState.Starting, is HudUiState.Connected, is HudUiState.LinkLost -> Unit
        }
    }
}

@Composable
private fun DatagramCount(port: Int?, datagramCount: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = datagramCount.toString(), style = GcsTheme.telemetryTypography.valueLarge)
        Text(
            text = stringResource(id = R.string.hud_datagrams_received),
            style = MaterialTheme.typography.labelLarge,
        )
        Text(
            text = if (port == null) {
                stringResource(id = R.string.hud_playing_recording)
            } else {
                stringResource(id = R.string.hud_listening_on_port, port)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
internal fun Disclaimer() {
    Text(
        text = stringResource(id = R.string.hud_disclaimer).uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = GcsTheme.colors.caution,
    )
}

internal val ChipShape = RoundedCornerShape(8.dp)
