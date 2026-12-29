package com.owindev.gcs.feature.hud

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.owindev.gcs.core.designsystem.R as DesignSystemR
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.alert.Alert
import com.owindev.gcs.core.domain.alert.AlertLevel
import com.owindev.gcs.core.domain.alert.EnergyLimitSource
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotStopReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurity
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The link-lost emergency and the vehicle's last known data on a phone (REQ-017): the emergency first and largest,
 * the last data on screen below or beside it, whatever banners, messages, orientation or font scale. The heights
 * are a 360 × 640 dp phone's less its system bars. Names use underscores: DEX before API 30 refuses spaces.
 */
class LinkLostPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    @Test
    fun `GIVEN_a_phone_upright_WHEN_the_link_is_lost_THEN_the_last_data_are_below_the_emergency`() {
        show(size = Upright, language = SPANISH)

        val result = lastDataBelowEmergency(SPANISH)

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_phone_upright_WHEN_the_link_is_lost_THEN_the_banners_leave_the_vehicle_in_sight`() {
        show(size = Upright, language = SPANISH)

        val vehicle = compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot
        val result = listOf(
            vehicle.overlaps(emergencyBanner(SPANISH)),
            vehicle.overlaps(messagesButton(SPANISH).performScrollTo().fetchSemanticsNode().boundsInRoot),
        )

        result shouldBeEqualTo listOf(false, false)
    }

    @Test
    fun `GIVEN_a_phone_upright_in_English_WHEN_the_link_is_lost_THEN_the_last_data_are_below_the_emergency`() {
        show(size = Upright, language = ENGLISH)

        val result = lastDataBelowEmergency(ENGLISH)

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_the_message_list_open_WHEN_scrolled_to_its_end_THEN_the_emergency_stays_whole_and_uncovered`() {
        show(size = Upright, language = SPANISH)
        messagesButton(SPANISH).performScrollTo().performClick()
        compose.onNodeWithText(LOST.messages.kept.last().text, substring = true, useUnmergedTree = true)
            .performScrollTo()
        compose.waitForIdle()

        val result = listOf(onScreen(emergency(SPANISH)), othersOverlapping(emergencyBanner(SPANISH)).isEmpty())

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_a_replay_WHEN_the_link_is_lost_THEN_its_banner_the_emergency_and_the_last_data_come_in_order`() {
        show(size = Upright, language = SPANISH, replay = REPLAY)

        val result = listOf(
            emergency(SPANISH).top >= bounds(text(SPANISH, R.string.hud_replay_title).uppercase(), SPANISH).bottom,
            lastDataBelowEmergency(SPANISH),
        )

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_a_phone_on_its_side_WHEN_the_link_is_lost_THEN_the_last_data_show_and_nothing_covers_LOST`() {
        show(size = OnItsSide, language = SPANISH)

        val emergency = emergencyBanner(SPANISH)
        val lastData = lastData(SPANISH)
        val result = listOf(
            onScreen(lastData),
            lastData.top >= emergency.bottom || lastData.left >= emergency.right,
            othersOverlapping(emergency).isEmpty(),
        )

        result shouldBeEqualTo listOf(true, true, true)
    }

    @Test
    fun `GIVEN_a_font_scale_of_1_3_WHEN_the_link_is_lost_THEN_LOST_is_the_largest_and_the_last_data_show`() {
        show(size = Upright, language = SPANISH, fontScale = LARGE_FONT)

        val title = text(SPANISH, R.string.hud_link_lost_title).uppercase()
        val result = listOf(
            largestText() == title,
            onScreen(lastData(SPANISH)),
        )

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_a_replay_at_a_font_scale_of_1_3_WHEN_the_link_is_lost_THEN_the_emergency_and_last_data_are_whole`() {
        show(size = Upright, language = SPANISH, fontScale = LARGE_FONT, replay = REPLAY)

        val result = listOf(emergency(SPANISH), since(SPANISH), lastKnown(SPANISH), lastData(SPANISH)).map(::onScreen)

        result shouldBeEqualTo List(4) { true }
    }

    @Test
    fun `GIVEN_a_fault_of_this_device_WHEN_the_link_is_lost_on_a_phone_THEN_the_last_mode_and_state_are_whole`() {
        show(size = Upright, language = SPANISH, state = LOST.copy(localFault = LocalLinkFault.Unstable))

        val result = listOf(emergency(SPANISH), lastKnown(SPANISH)).map(::onScreen)

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_another_vehicle_on_the_link_WHEN_the_link_is_lost_THEN_the_banners_leave_the_vehicle_in_sight`() {
        show(size = Upright, language = SPANISH, state = LOST.copy(otherVehicles = listOf(OTHER_SYSTEM)))

        val vehicle = compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot
        val result = listOf(
            vehicle.overlaps(emergencyBanner(SPANISH)),
            vehicle.overlaps(bounds(otherVehicles(SPANISH), SPANISH)),
            onScreen(lastData(SPANISH)),
        )

        result shouldBeEqualTo listOf(false, false, true)
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_WHEN_the_link_is_lost_THEN_its_warning_is_whole_and_off_the_vehicle`() {
        show(size = Upright, language = SPANISH, upload = INCOMPLETE)

        val result = trouble(SPANISH, R.string.hud_upload_incomplete_short)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_in_English_WHEN_the_link_is_lost_THEN_its_warning_is_whole`() {
        show(size = Upright, language = ENGLISH, upload = INCOMPLETE)

        val result = trouble(ENGLISH, R.string.hud_upload_incomplete_short)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_upload_ending_WHEN_the_link_is_lost_THEN_its_line_is_whole_and_off_the_vehicle`() {
        show(size = Upright, language = SPANISH, upload = ENDING)

        val result = trouble(SPANISH, R.string.hud_upload_stopping)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_warning_and_an_upload_WHEN_the_link_is_lost_on_a_phone_THEN_nothing_covers_the_vehicle`() {
        show(size = Upright, language = SPANISH, upload = BOTH)

        val result = trouble(SPANISH, R.string.hud_upload_incomplete_short, R.string.hud_upload_stopping)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_warning_and_an_upload_in_English_WHEN_the_link_is_lost_THEN_nothing_covers_the_vehicle`() {
        show(size = Upright, language = ENGLISH, upload = BOTH)

        val result = trouble(ENGLISH, R.string.hud_upload_incomplete_short, R.string.hud_upload_stopping)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_warning_and_an_upload_WHEN_the_link_is_lost_on_a_tablet_THEN_nothing_covers_the_vehicle`() {
        show(size = Tablet, language = SPANISH, upload = BOTH)

        val result = trouble(SPANISH, R.string.hud_upload_incomplete_short, R.string.hud_upload_stopping)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_warning_and_an_upload_WHEN_the_link_is_lost_on_an_upright_tablet_THEN_the_vehicle_is_clear`() {
        show(size = TabletUpright, language = SPANISH, upload = BOTH)

        val result = trouble(SPANISH, R.string.hud_upload_incomplete_short, R.string.hud_upload_stopping)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_clock_behind_WHEN_the_link_is_lost_on_a_phone_THEN_its_line_is_whole_and_off_the_vehicle`() {
        show(size = Upright, language = SPANISH, security = CLOCK_BEHIND)

        val result = trouble(SPANISH, R.string.hud_signing_lost_clock_behind)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_clock_behind_in_English_WHEN_the_link_is_lost_on_a_phone_THEN_its_line_is_whole`() {
        show(size = Upright, language = ENGLISH, security = CLOCK_BEHIND)

        val result = trouble(ENGLISH, R.string.hud_signing_lost_clock_behind)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_unreadable_key_WHEN_the_link_is_lost_on_a_phone_THEN_its_line_is_whole_and_off_the_vehicle`() {
        show(size = Upright, language = SPANISH, security = UNREADABLE)

        val result = trouble(SPANISH, R.string.hud_signing_lost_key_unreadable)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_font_scale_of_1_3_WHEN_lost_with_a_signing_warning_THEN_it_and_the_last_data_are_whole`() {
        val security = mutableStateOf(LONGEST_CHIP)
        show(Upright, SPANISH, LARGE_FONT, replay = null, mutableStateOf(LOST), security = security)
        val vehicle = compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot

        val result = listOf(CLOCK_BEHIND, UNREADABLE, REJECTED).map {
            security.value = it
            compose.waitForIdle()
            val line = bounds(text(SPANISH, securityLinesOf(it, LOST).single().text), SPANISH)
            val whole = listOf(line, emergency(SPANISH), lastKnown(SPANISH), lastData(SPANISH)).all(::onScreen)
            whole to compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot
        }

        result shouldBeEqualTo List(3) { true to vehicle }
    }

    @Test
    fun `GIVEN_rejected_frames_and_a_mission_left_incomplete_WHEN_on_its_side_THEN_its_warning_comes_first`() {
        show(size = OnItsSide, language = SPANISH, upload = INCOMPLETE, security = REJECTED)

        val result = onScreen(bounds(text(SPANISH, R.string.hud_upload_incomplete_short, SYSTEM), SPANISH))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_rejected_frames_and_a_mission_left_incomplete_WHEN_connected_THEN_its_warning_is_whole`() {
        show(size = Upright, language = SPANISH, state = CONNECTED, upload = INCOMPLETE, security = REJECTED)

        val incomplete = bounds(incompleteMission(SPANISH), SPANISH)
        val rejected = compose.onNodeWithText(
            text(SPANISH, R.string.hud_signing_rejected_streams),
            useUnmergedTree = true,
        )
        val result = listOf(
            onScreen(incomplete),
            rejected.fetchSemanticsNode().positionInRoot.y >= incomplete.bottom,
        )

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_rejected_frames_a_warning_and_an_upload_WHEN_the_link_is_lost_THEN_nothing_covers_the_vehicle`() {
        show(size = Upright, language = SPANISH, upload = BOTH, security = REJECTED)

        val result = trouble(
            SPANISH,
            R.string.hud_signing_lost_streams,
            R.string.hud_upload_incomplete_short,
            R.string.hud_upload_stopping,
        )

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_rejected_frames_a_warning_and_an_upload_WHEN_the_link_is_lost_on_a_tablet_THEN_all_is_whole`() {
        show(size = Tablet, language = SPANISH, upload = BOTH, security = REJECTED)

        val result = trouble(
            SPANISH,
            R.string.hud_signing_lost_streams,
            R.string.hud_upload_incomplete_short,
            R.string.hud_upload_stopping,
        )

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_the_output_stopped_and_every_warning_WHEN_the_link_is_lost_THEN_nothing_covers_the_vehicle`() {
        show(size = Upright, language = SPANISH, upload = BOTH, security = REJECTED, cot = COT_STOPPED)

        val result = trouble(
            SPANISH,
            R.string.hud_signing_lost_streams,
            R.string.hud_upload_incomplete_short,
            R.string.hud_upload_stopping,
        )

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_the_output_stopped_WHEN_the_link_is_lost_on_a_phone_THEN_its_line_can_be_read_whole`() {
        show(size = Upright, language = SPANISH, cot = COT_STOPPED)
        val stopped = text(SPANISH, COT_STOPPED.text)
        compose.onNodeWithText(stopped, useUnmergedTree = true).performScrollTo()

        val result = listOf(bounds(stopped, SPANISH), emergency(SPANISH)).map(::onScreen)

        result shouldBeEqualTo listOf(true, true)
    }

    @Test
    fun `GIVEN_the_output_stopped_WHEN_the_link_is_lost_on_a_tablet_THEN_nothing_covers_the_vehicle`() {
        show(size = Tablet, language = SPANISH, upload = BOTH, security = REJECTED, cot = COT_STOPPED)

        val result = trouble(SPANISH, R.string.hud_signing_lost_streams, R.string.hud_upload_incomplete_short)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_WHEN_the_output_stops_THEN_its_warning_stays_whole_where_it_was`() {
        val cot = mutableStateOf<CotLine?>(null)
        show(Upright, SPANISH, state = mutableStateOf(CONNECTED), upload = INCOMPLETE, cot = cot, bar = BAR)
        val before = bounds(incompleteMission(SPANISH), SPANISH)
        cot.value = COT_STOPPED
        val stopped = text(SPANISH, COT_STOPPED.text)
        compose.onNodeWithText(stopped, useUnmergedTree = true).performScrollTo()

        val result = listOf(incompleteMission(SPANISH), stopped).map { bounds(it, SPANISH) }

        result.map(::onScreen) shouldBeEqualTo listOf(true, true)
        result.first() shouldBeEqualTo before
    }

    @Test
    fun `GIVEN_each_line_of_the_output_WHEN_connected_with_warnings_THEN_attitude_and_speed_stay_in_sight`() {
        val result = cotLinesHidingTelemetry(Upright)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_each_line_of_the_output_WHEN_connected_on_its_side_THEN_attitude_and_speed_stay_in_sight`() {
        val result = cotLinesHidingTelemetry(OnItsSide)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_each_line_of_the_output_at_a_font_scale_of_1_3_WHEN_connected_THEN_attitude_and_speed_stay_in_sight`() {
        val result = cotLinesHidingTelemetry(Upright, LARGE_FONT)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_each_line_of_the_output_in_English_at_1_3_WHEN_connected_THEN_attitude_and_speed_stay_in_sight`() {
        val result = cotLinesHidingTelemetry(Upright, LARGE_FONT, ENGLISH)

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_alert_or_a_mission_warning_WHEN_the_output_shows_THEN_neither_is_cut_nor_over_the_vehicle`() {
        val cot = mutableStateOf<CotLine?>(null)
        val state = mutableStateOf<HudUiState>(QUIET)
        val upload = mutableStateOf(UploadNotice())
        showBanners(state, upload, cot)

        val result = listOf(QUIET.copy(alert = ALERT) to UploadNotice(), QUIET to INCOMPLETE).flatMap { (hud, notice) ->
            state.value = hud
            upload.value = notice
            (listOf(null) + COT_LINES).map {
                cot.value = it
                compose.waitForIdle()
                bannersOnVehicle()
            }
        }

        result shouldBeEqualTo List(result.size) { emptyList() }
    }

    @Test
    fun `GIVEN_the_output_stopped_WHEN_connected_on_its_side_THEN_its_line_can_be_read_whole`() {
        show(OnItsSide, SPANISH, state = mutableStateOf(CONNECTED), cot = mutableStateOf(COT_STOPPED), bar = BAR)
        val stopped = text(SPANISH, COT_STOPPED.text)
        compose.onNodeWithText(stopped, useUnmergedTree = true).performScrollTo()

        val result = onScreen(bounds(stopped, SPANISH))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_the_banners_scrolled_down_on_its_side_WHEN_the_link_is_lost_THEN_the_warning_is_in_sight`() {
        val state = mutableStateOf<HudUiState>(CONNECTED.copy(messages = LOST.messages))
        show(size = OnItsSide, language = SPANISH, state = state, upload = INCOMPLETE)
        messagesButton(SPANISH).performScrollTo()
        state.value = LOST

        compose.waitForIdle()

        onScreen(bounds(text(SPANISH, R.string.hud_upload_incomplete_short, SYSTEM), SPANISH)) shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_WHEN_the_vehicle_is_connected_THEN_its_warning_is_whole`() {
        show(size = Upright, language = SPANISH, state = CONNECTED, upload = INCOMPLETE)

        val result = onScreen(bounds(incompleteMission(SPANISH), SPANISH))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_WHEN_replaying_THEN_its_warning_says_it_is_not_the_replays`() {
        show(size = Upright, language = SPANISH, replay = REPLAY, state = CONNECTED, upload = INCOMPLETE)

        val warning = text(SPANISH, R.string.hud_upload_not_replay, incompleteMission(SPANISH))
        val result = onScreen(bounds(warning, SPANISH))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_mission_left_incomplete_WHEN_no_vehicle_is_heard_THEN_its_warning_is_whole`() {
        show(size = Upright, language = SPANISH, state = WAITING, upload = INCOMPLETE)

        val result = onScreen(bounds(incompleteMission(SPANISH), SPANISH))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_the_panel_scrolled_down_WHEN_the_link_is_lost_THEN_the_last_data_header_is_in_sight`() {
        val state = mutableStateOf<HudUiState>(CONNECTED)
        show(size = Upright, language = SPANISH, state = state)
        compose.onNodeWithText(PORT.toString(), substring = true).performScrollTo()
        state.value = LOST

        compose.waitForIdle()

        onScreen(lastData(SPANISH)) shouldBeEqualTo true
    }

    private fun show(
        size: DpSize,
        language: Locale,
        fontScale: Float = 1f,
        replay: ReplayBanner? = null,
        state: HudUiState = LOST,
        upload: UploadNotice = UploadNotice(),
        security: LinkSecurity = LONGEST_CHIP,
        cot: CotLine? = null,
    ) = show(
        size,
        language,
        fontScale,
        replay,
        mutableStateOf(state),
        upload,
        mutableStateOf(security),
        mutableStateOf(cot),
    )

    private fun show(
        size: DpSize,
        language: Locale,
        fontScale: Float = 1f,
        replay: ReplayBanner? = null,
        state: State<HudUiState>,
        upload: UploadNotice = UploadNotice(),
        security: State<LinkSecurity> = mutableStateOf(LONGEST_CHIP),
        cot: State<CotLine?> = mutableStateOf(null),
        bar: CommandBar? = null,
    ) {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(size) then
                    DeviceConfigurationOverride.FontScale(fontScale) then
                    DeviceConfigurationOverride.Locales(LocaleList(language.toLanguageTag())),
            ) {
                GcsTheme {
                    HudContent(
                        state = state.value,
                        onAcknowledgeAlert = {},
                        replay = replay,
                        upload = upload,
                        security = security.value,
                        cot = cot.value,
                        commands = CommandsUiState(bar = bar),
                        map = { VehicleOnMap(it) },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /**
     * Where the map's camera puts the vehicle (`MapScreen`): the middle of the part the HUD leaves it above the map's
     * controls, but never with less than the marker's room above them.
     */
    @Composable
    private fun VehicleOnMap(insets: PaddingValues) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val top = minOf(insets.calculateTopPadding(), (maxHeight - MAP_CONTROLS - MARKER).coerceAtLeast(0.dp))
            val start = insets.calculateStartPadding(LayoutDirection.Ltr)
            Box(modifier = Modifier.fillMaxSize().padding(start = start, top = top, bottom = MAP_CONTROLS)) {
                Box(modifier = Modifier.align(Alignment.Center).size(MARKER).testTag(VEHICLE_TAG))
            }
        }
    }

    private fun messagesButton(language: Locale) =
        compose.onNodeWithText(text(language, R.string.hud_messages_count, KEPT).uppercase())

    /** The whole emergency banner, the live region holding the title, border included. */
    private fun emergencyBanner(language: Locale): Rect = compose
        .onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and
                hasAnyDescendant(hasText(text(language, R.string.hud_link_lost_title).uppercase())),
            useUnmergedTree = true,
        )
        .fetchSemanticsNode()
        .boundsInRoot

    private fun lastDataBelowEmergency(language: Locale): Boolean {
        val lastData = lastData(language)
        return onScreen(lastData) && lastData.top >= emergency(language).bottom
    }

    private fun emergency(language: Locale) = bounds(text(language, R.string.hud_link_lost_title).uppercase(), language)

    private fun lastData(language: Locale) =
        bounds(text(language, R.string.hud_last_data, lostFor(language)).uppercase(), language)

    private fun since(language: Locale) =
        bounds(text(language, R.string.hud_link_lost_since, lostFor(language)), language)

    /** The only place a phone says the last mode and armed state while the link is lost. */
    private fun lastKnown(language: Locale) = bounds(
        listOf(
            text(language, R.string.hud_last_known),
            text(language, R.string.hud_system, SYSTEM),
            MODE,
            text(language, R.string.hud_disarmed),
        ).joinToString(separator = " · ").uppercase(),
        language,
    )

    private fun otherVehicles(language: Locale) = localised(language).resources
        .getQuantityString(R.plurals.hud_other_vehicles, 1, OTHER_SYSTEM.toString())

    /** Each of [lines], the emergency or the last data not whole on screen, and whatever covers the vehicle. */
    private fun trouble(language: Locale, vararg lines: Int): List<String> {
        val vehicle = compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot
        val whole = lines.associate { text(language, it, SYSTEM).let { line -> line to bounds(line, language) } } +
            mapOf(
                "emergency" to emergency(language),
                "last known" to lastKnown(language),
                "last data" to lastData(language),
            )
        // The text or, around it, the banner that announces it.
        val covering = compose
            .onAllNodes(
                HasText or SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion),
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
            .map { it.boundsInRoot }
            .filter(vehicle::overlaps)
        return whole.filterValues { !onScreen(it) }.map { "${it.key} cut: $whole" } +
            covering.map { "$it covers $vehicle: $whole" }
    }

    private fun incompleteMission(language: Locale) = localised(language).resources
        .getQuantityString(R.plurals.hud_upload_incomplete, 1, SYSTEM.toString())

    private fun lostFor(language: Locale) =
        text(language, DesignSystemR.string.elapsed_seconds, LOST_FOR.inWholeSeconds.toInt())

    /** Where the node with [text] is drawn, clipped by its parents; empty unless it is drawn whole. */
    private fun bounds(text: String, language: Locale): Rect {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode("$text in $language")
        val shown = node.boundsInRoot
        val whole = abs(shown.width - node.size.width) <= 1f && abs(shown.height - node.size.height) <= 1f
        return if (whole) shown else Rect.Zero
    }

    private fun showBanners(state: State<HudUiState>, upload: State<UploadNotice>, cot: State<CotLine?>) {
        val phone = DeviceConfigurationOverride.ForcedSize(Upright) then
            DeviceConfigurationOverride.Locales(LocaleList("es"))
        compose.setContent {
            DeviceConfigurationOverride(phone) {
                GcsTheme {
                    HudContent(
                        state = state.value,
                        onAcknowledgeAlert = {},
                        upload = upload.value,
                        cot = cot.value,
                        commands = CommandsUiState(bar = BAR),
                        map = { VehicleOnMap(it) },
                    )
                }
            }
        }
    }

    /** The banners, each a live region, that cover the vehicle or are cut; the output's line is not one of them. */
    private fun bannersOnVehicle(): List<String> {
        val vehicle = compose.onNodeWithTag(VEHICLE_TAG).fetchSemanticsNode().boundsInRoot
        val line = hasText("Cursor on Target", substring = true)
        val banner = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion) and
            !(line or hasAnyDescendant(line))
        return compose
            .onAllNodes(banner, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .filter { it.boundsInRoot.overlaps(vehicle) || it.boundsInRoot.height < it.size.height - 1f }
            .map { "${it.boundsInRoot} of ${it.size} on $vehicle" }
    }

    /** In flight, with an alert, a mission left incomplete and the command bar. */
    private fun cotLinesHidingTelemetry(
        size: DpSize,
        fontScale: Float = 1f,
        language: Locale = SPANISH,
    ): List<CotLine?> {
        val cot = mutableStateOf<CotLine?>(null)
        val state = mutableStateOf(CONNECTED.copy(telemetry = PreviewPanel, alert = ALERT))
        show(size, language, fontScale, state = state, upload = INCOMPLETE, cot = cot, bar = BAR)
        return (listOf(null) + COT_LINES).filterNot {
            cot.value = it
            compose.waitForIdle()
            telemetryInSight(if (language == SPANISH) listOf("ALABEO", "8,4") else listOf("ROLL", "8.4"))
        }
    }

    /** The attitude and the first row of values, drawn whole. */
    private fun telemetryInSight(texts: List<String>): Boolean = texts.all {
        val node = compose.onNodeWithText(it, substring = true, useUnmergedTree = true).fetchSemanticsNode()
        node.boundsInRoot.height >= node.size.height - 1f && onScreen(node.boundsInRoot)
    }

    private fun onScreen(node: Rect): Boolean {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        return !node.isEmpty && node.top >= root.top && node.bottom <= root.bottom && node.left >= root.left &&
            node.right <= root.right
    }

    private fun othersOverlapping(emergency: Rect): List<String> = compose
        .onAllNodes(HasText, useUnmergedTree = true)
        .fetchSemanticsNodes()
        .filter { it.boundsInRoot.overlaps(emergency) && !emergency.containsAll(it.boundsInRoot) }
        .map { it.config.toString() }

    private fun largestText(): String = compose
        .onAllNodes(HasText, useUnmergedTree = true)
        .fetchSemanticsNodes()
        .mapNotNull { node ->
            val layouts = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            layouts.firstOrNull()?.let { it.layoutInput.text.text to it.layoutInput.style.fontSize.value }
        }
        .maxBy { it.second }
        .first

    private fun Rect.containsAll(other: Rect) =
        other.left >= left && other.top >= top && other.right <= right && other.bottom <= bottom

    private fun text(language: Locale, id: Int, vararg args: Any): String = localised(language).getString(id, *args)

    private fun localised(language: Locale): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        return base.createConfigurationContext(
            Configuration(base.resources.configuration).apply {
                setLocale(language)
            },
        )
    }

    private companion object {
        const val KEPT = 9
        const val LARGE_FONT = 1.3f
        val SPANISH: Locale = Locale.forLanguageTag("es")
        val ENGLISH: Locale = Locale.ENGLISH
        val Upright = DpSize(width = 360.dp, height = 564.dp)
        val OnItsSide = DpSize(width = 640.dp, height = 300.dp)

        /** A 1280 × 800 dp tablet less its system bars. */
        val Tablet = DpSize(width = 1280.dp, height = 752.dp)
        val TabletUpright = DpSize(width = 800.dp, height = 1232.dp)
        val LOST_FOR = 23.seconds
        const val VEHICLE_TAG = "vehicle"
        val MARKER = 60.dp

        /** The map's buttons and scale bar with their margin, once its attribution has folded. */
        val MAP_CONTROLS = 104.dp
        const val OTHER_SYSTEM = 2
        const val PORT = 14550
        val HasText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        const val SYSTEM = 1
        const val MODE = "Loiter"
        val INCOMPLETE = UploadNotice(incompleteOn = listOf(SYSTEM))
        val ENDING = UploadNotice(running = RunningUpload(SYSTEM, UploadProgress.Stopping))
        val LONGEST_CHIP = LinkSecurity(LinkSecurityStatus.SIGNED_NOT_VERIFIED)
        val CLOCK_BEHIND = LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED, clockBehind = true)
        val REJECTED = LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED, rejection = FrameRejection.TOO_MANY_STREAMS)
        val UNREADABLE = LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE)

        val BAR = CommandBar(
            ground = OfferedCommand(VehicleCommand.TAKE_OFF),
            returnToLaunch = OfferedCommand(VehicleCommand.RETURN_TO_LAUNCH),
            land = OfferedCommand(VehicleCommand.LAND),
        )
        val ALERT = AlertBanner.Showing(
            alert = Alert.BatteryLow(EnergyLimitSource.VEHICLE),
            occurrence = 1,
            acknowledgeable = true,
            others = 1,
            othersLevel = AlertLevel.ADVISORY,
            batteryRemaining = 18,
        )
        val COT_LINES =
            (
                listOf(CotOutputState.Sending, CotOutputState.WaitingForPosition, CotOutputState.NotSent) +
                    CotStopReason.entries.map(CotOutputState::Stopped)
                ).map(::cotLineOf)

        /** The longest of its texts, in Spanish. */
        val COT_STOPPED =
            checkNotNull(cotLineOf(CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS)))
        val BOTH = ENDING.copy(incompleteOn = INCOMPLETE.incompleteOn)
        val WAITING = HudUiState.WaitingForVehicle(port = PORT, datagramCount = 0L, linkUnstable = false)
        val REPLAY = ReplayBanner(recording = "flight.tlog", status = ReplayStatus.PLAYING)
        val VEHICLE = VehicleStatus(systemId = 1, flightMode = FlightMode.Named(MODE), armed = false)
        val CONNECTED = HudUiState.Connected(
            vehicle = VEHICLE,
            port = PORT,
            datagramCount = 42L,
            otherVehicles = listOf(OTHER_SYSTEM),
            linkUnstable = true,
        )
        val QUIET: HudUiState.Connected =
            CONNECTED.copy(telemetry = PreviewPanel, otherVehicles = emptyList(), linkUnstable = false)
        val LOST = HudUiState.LinkLost(
            lastKnown = VEHICLE,
            sinceLastHeartbeat = LOST_FOR,
            otherVehicles = emptyList(),
            messages = VehicleMessages(
                kept = (1..KEPT).map {
                    MessageLine(
                        text = "PreArm: GPS 1: Bad fix $it",
                        level = AlertLevel.EMERGENCY,
                        unknownSeverity = null,
                        age = it.seconds,
                        incomplete = false,
                        recorded = false,
                    )
                },
            ),
        )
    }
}
