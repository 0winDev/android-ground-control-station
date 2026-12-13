package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteItem
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * An item's values typed by the operator, through semantics as TalkBack does (REQ-061, REQ-007). Names use underscores:
 * DEX before API 30 (minSdk 26) refuses spaces in method names.
 */
class ItemDetailsTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var value: RouteItem by mutableStateOf(WAYPOINT)
    private var refused by mutableStateOf(emptySet<ItemField>())
    private var typed by mutableStateOf(TypedItem())
    private val typing = mutableListOf<Pair<Int, ItemField>>()
    private val hemispheres = mutableListOf<Pair<Int, Hemisphere>>()
    private val applied = mutableListOf<Pair<Int, TypedItem>>()
    private val actions = TypingActions(
        onTyping = { item, field, text ->
            typing += item to field
            typed = typed.with(field, text)
        },
        onHemisphere = { item, hemisphere ->
            hemispheres += item to hemisphere
            typed = typed.with(hemisphere)
        },
        onApply = { item -> applied += item to typed },
    )

    @Test
    fun `GIVEN_nothing_typed_WHEN_shown_THEN_it_has_the_route_s_values_and_nothing_to_apply`() {
        show()

        val result = listOf("30.5", "5", "35.3632621", "149.1652374", "MGRS 55H FA 96719 84519")

        result.forEach { compose.onNodeWithText(it).assertExists() }
        listOf("South", "East").forEach { compose.onNodeWithContentDescription(it).assertIsSelected() }
        listOf("North", "West").forEach { compose.onNodeWithContentDescription(it).assertIsNotSelected() }
        apply().assertIsNotEnabled()
    }

    @Test
    fun `GIVEN_a_position_typed_WHEN_applied_THEN_it_is_sent_whole_and_the_old_MGRS_is_gone`() {
        show()

        field("Latitude (°)").performTextReplacement("40.5")
        field("Longitude (°)").performTextReplacement("3.5")
        listOf("North", "West").forEach {
            compose.onNodeWithContentDescription(it).performSemanticsAction(SemanticsActions.OnClick)
        }
        apply().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val result = applied.toList()

        result shouldBeEqualTo
            listOf(ITEM to TypedItem(latitude = "40.5", south = false, longitude = "3.5", west = true))
        compose.onNodeWithText("MGRS once applied").assertExists()
        listOf("North", "West").forEach { compose.onNodeWithContentDescription(it).assertIsSelected() }
    }

    @Test
    fun `GIVEN_each_hemisphere_WHEN_tapped_THEN_it_is_chosen_for_the_item_shown`() {
        show()

        listOf("North", "South", "West", "East").forEach {
            compose.onNodeWithContentDescription(it).performSemanticsAction(SemanticsActions.OnClick)
        }
        val result = hemispheres.toList()

        result shouldBeEqualTo
            listOf(Hemisphere.NORTH, Hemisphere.SOUTH, Hemisphere.WEST, Hemisphere.EAST).map { ITEM to it }
    }

    @Test
    fun `GIVEN_the_hemispheres_already_chosen_WHEN_tapped_THEN_nothing_waits`() {
        show()

        listOf("South", "East").forEach {
            compose.onNodeWithContentDescription(it).performSemanticsAction(SemanticsActions.OnClick)
        }
        val result = hemispheres.toList()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_position_refused_WHEN_shown_THEN_each_field_says_its_own_limit`() {
        refused = ItemField.Position
        show()

        val result = listOf("No sign, up to 90° and 7 decimals", "No sign, up to 180° and 7 decimals")

        result.forEach { compose.onNodeWithText(it, useUnmergedTree = true).assertExists() }
    }

    @Test
    fun `GIVEN_a_waypoint_near_the_pole_WHEN_shown_THEN_it_says_it_has_no_MGRS`() {
        value = WAYPOINT.copy(latitude = 89.0)
        show()

        val result = compose.onNodeWithText("MGRS not available outside UTM")

        result.assertExists()
    }

    @Test
    fun `GIVEN_an_altitude_typed_WHEN_applied_THEN_only_the_altitude_is_sent`() {
        show()

        field("Altitude (m)").performTextReplacement("45")
        apply().assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        val result = applied.toList()

        result shouldBeEqualTo listOf(ITEM to TypedItem(altitude = "45"))
    }

    @Test
    fun `GIVEN_a_hold_typed_WHEN_the_keyboard_s_Done_is_pressed_THEN_it_is_applied`() {
        show()

        field("Hold (s)").performTextReplacement("9")
        field("Hold (s)").performImeAction()
        val result = applied.toList()

        result shouldBeEqualTo listOf(ITEM to TypedItem(hold = "9"))
    }

    @Test
    fun `GIVEN_an_altitude_typed_WHEN_it_is_refused_THEN_the_text_stays_with_its_limits`() {
        typed = TypedItem(altitude = "200")
        refused = setOf(ItemField.ALTITUDE)
        show()

        val result = field("Altitude (m)")

        result.assert(hasText("200"))
        compose.onNodeWithText("From 2 to 120 m, up to 2 decimals", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `GIVEN_every_field_WHEN_each_is_typed_THEN_each_is_said_to_wait`() {
        show()

        field("Altitude (m)").performTextReplacement("45")
        field("Hold (s)").performTextReplacement("9")
        field("Latitude (°)").performTextReplacement("40")
        field("Longitude (°)").performTextReplacement("3")
        val result = typing.toList()

        result shouldBeEqualTo ItemField.entries.map { ITEM to it }
    }

    @Test
    fun `GIVEN_the_take_off_WHEN_shown_THEN_only_its_altitude_can_be_typed`() {
        value = RouteItem.TakeOff(altitudeMetres = 10.0)
        show()

        val result = compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size

        result shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN_a_waypoint_WHEN_shown_THEN_every_control_is_48_dp`() {
        show()

        val controls = compose.onAllNodes(hasClickAction() or hasSetTextAction())
        val result = controls.fetchSemanticsNodes().indices
            .filter { controls[it].getUnclippedBoundsInRoot().height < 48.dp }

        result shouldBeEqualTo emptyList()
    }

    private fun show() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("en"))) {
                GcsTheme {
                    Box(modifier = Modifier.width(320.dp)) {
                        ItemDetails(item = ITEM, value = value, typed = typed, refused = refused, actions = actions)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasText(label))

    private fun apply() = compose.onNode(hasClickAction() and hasText("APPLY"))

    private companion object {
        const val ITEM = 3
        val WAYPOINT = RouteItem.Waypoint(-35.3632621, 149.1652374, altitudeMetres = 30.5, holdSeconds = 5.0)
    }
}
