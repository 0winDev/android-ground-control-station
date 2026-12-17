package com.owindev.gcs.feature.hud

import android.content.res.Configuration
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.owindev.gcs.core.designsystem.theme.GcsTheme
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

/** The link's signature is always in sight (REQ-068), and takes no room from RTL and land. */
class SigningChipTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private val security = mutableStateOf(LinkSecurity.UNKNOWN)
    private val state = mutableStateOf<HudUiState>(CONNECTED)
    private val replay = mutableStateOf<ReplayBanner?>(null)

    @Test
    fun `GIVEN_a_phone_in_Spanish_WHEN_each_state_shows_THEN_its_words_RTL_and_land_are_whole`() {
        show(Phone, SPANISH)

        val result = LinkSecurityStatus.entries.flatMap { cutWith(it, SPANISH) }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_phone_in_English_at_a_font_scale_of_1_3_WHEN_each_state_shows_THEN_nothing_is_cut`() {
        show(Phone, Locale.ENGLISH, fontScale = 1.3f)

        val result = LinkSecurityStatus.entries.flatMap { cutWith(it, Locale.ENGLISH) }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_tablet_WHEN_each_state_shows_THEN_its_words_RTL_and_land_are_whole`() {
        show(Tablet, SPANISH)

        val result = LinkSecurityStatus.entries.flatMap { status ->
            security.value = LinkSecurity(status)
            compose.waitForIdle()
            cut(COMMANDS) + listOf(words(status, SPANISH).uppercase()).filter {
                compose.onAllNodesWithText(it).fetchSemanticsNodes().isEmpty()
            }
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_replay_WHEN_the_live_link_is_signed_THEN_the_chip_says_nothing_of_it`() {
        security.value = LinkSecurity(LinkSecurityStatus.SIGNED)
        replay.value = ReplayBanner(recording = "flight.tlog", status = ReplayStatus.PLAYING)
        show(Phone, SPANISH)

        val result = listOf(LinkSecurityStatus.SIGNED, LinkSecurityStatus.UNKNOWN).map { shown(it, SPANISH) }

        result shouldBeEqualTo listOf(0, 1)
    }

    @Test
    fun `GIVEN_a_phone_WHEN_the_link_is_lost_THEN_the_chip_stays`() {
        security.value = LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED)
        state.value = HudUiState.LinkLost(VEHICLE, sinceLastHeartbeat = 5.seconds, otherVehicles = emptyList())
        show(Phone, SPANISH)

        val result = cut(listOf(description(LinkSecurityStatus.NOTHING_VERIFIED, SPANISH)))

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_vehicle_WHEN_its_frames_are_rejected_THEN_the_reason_RTL_and_land_are_whole`() {
        show(Phone, SPANISH)

        val result = FrameRejection.entries.flatMap { reason ->
            cutLines(LinkSecurity(LinkSecurityStatus.SIGNED, keyWaiting = true, reason), SPANISH) + cut(COMMANDS)
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_no_vehicle_shown_on_a_phone_WHEN_each_warning_shows_THEN_it_can_be_read_whole`() {
        state.value = WAITING
        show(Phone, SPANISH, fontScale = 1.3f)

        val result = HIDDEN.flatMap { cutLines(it, SPANISH) }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_no_vehicle_shown_on_a_tablet_in_English_WHEN_each_warning_shows_THEN_it_can_be_read_whole`() {
        state.value = WAITING
        show(Tablet, Locale.ENGLISH)

        val result = HIDDEN.flatMap { cutLines(it, Locale.ENGLISH) }

        result shouldBeEqualTo emptyList()
    }

    /** Each line of [shown] that is not whole once scrolled to. */
    private fun cutLines(shown: LinkSecurity, language: Locale): List<String> {
        security.value = shown
        compose.waitForIdle()
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        return securityLinesOf(shown, state.value).map { text(it.text, language) }.filterNot { line ->
            val node = compose.onNodeWithText(line, useUnmergedTree = true).performScrollTo().fetchSemanticsNode()
            val bounds = node.boundsInRoot
            abs(bounds.height - node.size.height) <= 1f && bounds.bottom <= screen.bottom
        }
    }

    private fun show(size: DpSize, language: Locale, fontScale: Float = 1f) {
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
                        replay = replay.value,
                        commands = CommandsUiState(BAR),
                        security = security.value,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun cutWith(status: LinkSecurityStatus, language: Locale): List<String> {
        security.value = LinkSecurity(status)
        compose.waitForIdle()
        return cut(listOf(description(status, language)) + localised(COMMANDS, language))
    }

    private fun localised(commands: List<String>, language: Locale) =
        if (language == SPANISH) commands else listOf("RTL", "Land")

    /** Each of [descriptions] that is not whole on screen, and where it is. */
    private fun cut(descriptions: List<String>): List<String> {
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        return descriptions.mapNotNull { description ->
            val node = compose.onNodeWithContentDescription(description).fetchSemanticsNode()
            val shown = node.boundsInRoot
            val whole = abs(shown.width - node.size.width) <= 1f && abs(shown.height - node.size.height) <= 1f &&
                shown.right <= screen.right && shown.bottom <= screen.bottom
            "$description at $shown in $screen".takeUnless { whole }
        }
    }

    private fun shown(status: LinkSecurityStatus, language: Locale): Int =
        compose.onAllNodesWithContentDescription(description(status, language)).fetchSemanticsNodes().size

    private fun description(status: LinkSecurityStatus, language: Locale) =
        "${text(R.string.hud_signing_label, language)} ${words(status, language)}"

    private fun words(status: LinkSecurityStatus, language: Locale) = text(
        when (status) {
            LinkSecurityStatus.UNKNOWN -> R.string.hud_no_value
            LinkSecurityStatus.UNSIGNED -> R.string.hud_signing_unsigned
            LinkSecurityStatus.SIGNED_NOT_VERIFIED -> R.string.hud_signing_not_verified
            LinkSecurityStatus.SIGNED -> R.string.hud_signing_signed
            LinkSecurityStatus.NOTHING_VERIFIED -> R.string.hud_signing_nothing_verified
            LinkSecurityStatus.KEY_UNREADABLE -> R.string.hud_signing_key_unreadable
        },
        language,
    )

    private fun text(id: Int, language: Locale): String {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val localised = Configuration(base.resources.configuration).apply { setLocale(language) }
        return base.createConfigurationContext(localised).getString(id)
    }

    private companion object {
        val SPANISH: Locale = Locale.forLanguageTag("es")

        /** A 360 × 640 dp phone and a 1280 × 800 dp tablet less their system bars. */
        val Phone = DpSize(width = 360.dp, height = 564.dp)
        val Tablet = DpSize(width = 1280.dp, height = 752.dp)
        val COMMANDS = listOf("RTL", "Aterrizar")
        val VEHICLE = VehicleStatus(systemId = 1, flightMode = FlightMode.Named("Loiter"), armed = true)
        val CONNECTED = HudUiState.Connected(
            vehicle = VEHICLE,
            port = 14550,
            datagramCount = 42L,
            otherVehicles = emptyList(),
        )
        val WAITING = HudUiState.WaitingForVehicle(port = 14550, datagramCount = 42L, linkUnstable = false)
        val HIDDEN = listOf(LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE, keyWaiting = true)) +
            FrameRejection.entries.map {
                LinkSecurity(LinkSecurityStatus.NOTHING_VERIFIED, keyWaiting = true, rejection = it, clockBehind = true)
            }
        val BAR = CommandBar(
            ground = OfferedCommand(VehicleCommand.TAKE_OFF),
            returnToLaunch = OfferedCommand(VehicleCommand.RETURN_TO_LAUNCH),
            land = OfferedCommand(VehicleCommand.LAND),
        )
    }
}
