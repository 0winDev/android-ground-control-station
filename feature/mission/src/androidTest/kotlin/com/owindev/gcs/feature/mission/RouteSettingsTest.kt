package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The route's name, radius and Save, through semantics as TalkBack does (REQ-061, REQ-007). Names use underscores: DEX
 * before API 30 (minSdk 26) refuses spaces in method names.
 */
class RouteSettingsTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var state by mutableStateOf(MissionUiState(route = ROUTE, name = NAME))
    private var item by mutableStateOf(TypedItem())
    private var settings by mutableStateOf<TypedSettings?>(null)
    private val applied = mutableListOf<TypedSettings?>()
    private var saves = 0
    private var lists = 0
    private var uploads = 0

    @Test
    fun `GIVEN_a_name_and_a_radius_typed_WHEN_Done_is_pressed_THEN_both_are_applied`() {
        show()
        button("North field").performSemanticsAction(SemanticsActions.OnClick)

        field("Name").performTextReplacement("South field")
        field("Geofence radius (m)").performTextReplacement("300")
        field("Geofence radius (m)").performImeAction()
        val result = applied.toList()

        result shouldBeEqualTo listOf(TypedSettings(name = "South field", radius = "300"))
    }

    @Test
    fun `GIVEN_open_settings_WHEN_nothing_is_typed_THEN_they_show_the_route_s_and_there_is_nothing_to_apply`() {
        settings = TypedSettings()
        show()

        val result = button("APPLY")

        result.assertIsNotEnabled()
        listOf("North field", "250.5").forEach { compose.onNode(hasSetTextAction() and hasText(it)).assertExists() }
    }

    @Test
    fun `GIVEN_an_unsaved_route_WHEN_save_is_tapped_THEN_it_is_asked_for_once`() {
        show()

        button("SAVE").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val result = saves

        result shouldBeEqualTo 1
        compose.onNode(hasText("Unsaved changes")).assertExists()
    }

    @Test
    fun `GIVEN_a_text_not_applied_in_an_item_or_the_settings_WHEN_shown_THEN_save_waits_and_says_why`() {
        show()

        item = TypedItem(altitude = "45")
        compose.waitForIdle()
        button("SAVE").assertIsNotEnabled()
        item = TypedItem()
        settings = TypedSettings(radius = "300")
        compose.waitForIdle()
        val result = button("SAVE")

        result.assertIsNotEnabled()
        compose.onNode(hasText("Typed, not applied")).assertExists()
    }

    @Test
    fun `GIVEN_a_saved_route_WHEN_shown_THEN_it_says_so_and_save_has_nothing_to_do`() {
        state = state.copy(saved = SavedRoute(RouteId(1), NAME, ROUTE))
        show()

        val result = button("SAVE")

        result.assertIsNotEnabled()
        compose.onNode(hasText("Saved")).assertExists()
    }

    @Test
    fun `GIVEN_a_failed_save_WHEN_shown_THEN_it_says_so_and_save_can_be_tried_again`() {
        state = state.copy(saveFailed = true)
        show()

        val result = button("SAVE")

        result.assertIsEnabled()
        compose.onNode(hasText("Not saved: the storage failed")).assertExists()
    }

    @Test
    fun `GIVEN_a_failed_save_WHEN_the_route_is_again_as_saved_THEN_it_says_saved`() {
        state = state.copy(saved = SavedRoute(RouteId(1), NAME, ROUTE), saveFailed = true)
        show()

        val result = compose.onNode(hasText("Saved"))

        result.assertExists()
        compose.onNode(hasText("Not saved: the storage failed")).assertDoesNotExist()
    }

    @Test
    fun `GIVEN_a_failed_save_WHEN_a_text_waits_THEN_the_text_is_why_save_waits`() {
        state = state.copy(saveFailed = true)
        item = TypedItem(altitude = "45")
        show()

        val result = compose.onNode(hasText("Typed, not applied"))

        result.assertExists()
        button("SAVE").assertIsNotEnabled()
    }

    @Test
    fun `GIVEN_open_settings_WHEN_shown_THEN_every_control_is_48_dp_high`() {
        settings = TypedSettings()
        show()

        val result = listOf("SAVE", "ROUTES", "UPLOAD", "APPLY").filter {
            button(it).getUnclippedBoundsInRoot().height <
                48.dp
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_text_not_applied_WHEN_routes_is_tapped_THEN_the_list_opens`() {
        settings = TypedSettings(radius = "300")
        show()

        button("ROUTES").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val result = lists

        result shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN_a_text_not_applied_WHEN_it_is_applied_THEN_only_then_can_the_route_be_uploaded`() {
        settings = TypedSettings(radius = "300")
        show()
        button("UPLOAD").assertIsNotEnabled()

        settings = null
        compose.waitForIdle()
        button("UPLOAD").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val result = uploads

        result shouldBeEqualTo 1
    }

    private fun show() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("en"))) {
                GcsTheme {
                    Surface(modifier = Modifier.width(328.dp)) {
                        RouteSettings(
                            state = state,
                            typed = Typed(item = { item }, settings = { settings }),
                            actions = SettingsActions(
                                onToggle = { settings = if (settings == null) TypedSettings() else null },
                                onTyping = { field, text -> settings = settings?.with(field, text) },
                                onApply = { applied += settings },
                                onSave = { saves += 1 },
                                onRoutes = { lists += 1 },
                                onUpload = { uploads += 1 },
                            ),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun button(text: String) = compose.onNode(hasClickAction() and !hasSetTextAction() and hasText(text))

    private companion object {
        val NAME = checkNotNull(RouteName.of("North field"))
        val ROUTE = RouteEditing.newRoute().copy(geofenceRadiusMetres = 250.5)
    }
}
