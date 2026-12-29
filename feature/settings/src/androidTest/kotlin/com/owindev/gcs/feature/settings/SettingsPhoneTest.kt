package com.owindev.gcs.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotStopReason
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The settings on a 360 × 640 dp phone in Spanish (REQ-034, REQ-071). Names use underscores: DEX before API 30 refuses
 * spaces in method names.
 */
class SettingsPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private val opened = mutableListOf<String>()
    private var backs = 0
    private val cot = mutableStateOf(OFF)
    private val typed = mutableStateOf(typedOf(CotSettings()))
    private val switched = mutableListOf<Boolean>()

    @Before
    fun setUp() {
        val uriHandler = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        val phone = DeviceConfigurationOverride.ForcedSize(DpSize(360.dp, 564.dp)) then
            DeviceConfigurationOverride.Locales(LocaleList("es"))
        compose.setContent {
            DeviceConfigurationOverride(phone) {
                CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                    GcsTheme {
                        SettingsContent(
                            cot = cot.value,
                            typed = { typed.value },
                            actions = CotActions(
                                onTurnOn = { switched += true },
                                onTurnOff = { switched += false },
                                onTyping = { field, text ->
                                    typed.value = CotTyped(typed.value.texts + (field to text))
                                },
                            ),
                            onBack = { backs++ },
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `GIVEN_the_settings_WHEN_each_licence_link_is_tapped_THEN_it_opens_its_page`() {
        val links = listOf(
            "https://www.openstreetmap.org/copyright",
            "https://openmaptiles.org/",
            "https://openfreemap.org/",
            "https://github.com/maputnik/osm-liberty",
            "https://openfontlicense.org/",
            "https://www.apache.org/licenses/LICENSE-2.0",
        )

        links.forEach { link ->
            compose.onNodeWithText(link).performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                .performClick()
        }

        opened shouldBeEqualTo links
    }

    @Test
    fun `GIVEN_the_settings_WHEN_shown_THEN_the_map_data_is_credited`() {
        val result = compose.onNodeWithText("Datos del mapa © colaboradores de OpenStreetMap").performScrollTo()

        result.assertIsDisplayed()
    }

    @Test
    fun `GIVEN_the_output_off_WHEN_its_switch_is_tapped_THEN_it_is_turned_on_once`() {
        compose.onNode(isToggleable()).performScrollTo().assertIsOff().assertHeightIsAtLeast(48.dp).performClick()

        switched shouldBeEqualTo listOf(true)
    }

    @Test
    fun `GIVEN_the_output_on_WHEN_its_switch_is_tapped_THEN_it_is_turned_off_and_the_fields_were_locked`() {
        cot.value = OFF.copy(on = true, output = CotOutputState.Sending)

        FIELDS.forEach { compose.onNodeWithText(it).performScrollTo().assertIsNotEnabled() }
        compose.onNode(isToggleable()).performScrollTo().assertIsOn().performClick()

        switched shouldBeEqualTo listOf(false)
    }

    @Test
    fun `GIVEN_an_address_WHEN_it_is_typed_THEN_the_field_takes_it_whole`() {
        compose.onNodeWithText("Dirección IPv4").performScrollTo().performTextInput("192.168.1.20")

        typed.value.texts[CotField.ADDRESS] shouldBeEqualTo "192.168.1.20"
    }

    @Test
    fun `GIVEN_every_field_refused_WHEN_shown_THEN_each_reason_can_be_read`() {
        cot.value = OFF.copy(refused = setOf(CotRefusal.ADDRESS, CotRefusal.PORT, CotRefusal.CALLSIGN))
        val reasons = listOf("192.168.1.20", "De 1 a 65535.", "Como mucho 32 caracteres")

        reasons.forEach {
            compose.onNodeWithText(it, substring = true, useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `GIVEN_the_vehicles_address_WHEN_refused_THEN_its_reason_shows_without_scrolling`() {
        cot.value = OFF.copy(refused = setOf(CotRefusal.VEHICLE_ADDRESS))

        val result = compose.onNodeWithText("El vehículo se oye", substring = true, useUnmergedTree = true)

        result.assertIsDisplayed()
    }

    @Test
    fun `GIVEN_an_output_stopped_and_not_kept_WHEN_shown_THEN_both_warnings_can_be_read`() {
        cot.value = OFF.copy(
            on = true,
            output = CotOutputState.Stopped(CotStopReason.VEHICLE_ADDRESS),
            notKept = true,
        )

        listOf("Detenido: el vehículo", "No se ha podido guardar").forEach {
            compose.onNodeWithText(it, substring = true).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `GIVEN_the_settings_WHEN_back_is_tapped_THEN_it_goes_back_once`() {
        compose.onNodeWithText("VOLVER").assertHeightIsAtLeast(48.dp).performClick()

        backs shouldBeEqualTo 1
    }

    private companion object {
        val OFF = CotSettingsUiState(on = false, output = CotOutputState.Off)
        val FIELDS = listOf("Dirección IPv4", "Puerto UDP", "Indicativo (opcional)")
    }
}
