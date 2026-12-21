package com.owindev.gcs.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * The settings on a 360 × 640 dp phone in Spanish (REQ-034). Names use underscores: DEX before API 30 refuses spaces
 * in method names.
 */
class SettingsPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private val opened = mutableListOf<String>()
    private var backs = 0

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
                    GcsTheme { SettingsScreen(onBack = { backs++ }) }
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
    fun `GIVEN_the_settings_WHEN_back_is_tapped_THEN_it_goes_back_once`() {
        compose.onNodeWithText("VOLVER").assertHeightIsAtLeast(48.dp).performClick()

        backs shouldBeEqualTo 1
    }
}
