package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The route's list as the operator and TalkBack use it (REQ-061, REQ-007). Names use underscores: DEX before API 30
 * (minSdk 26) refuses spaces in method names.
 */
class RouteItemListTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var state by mutableStateOf(MissionUiState(route = ROUTE, home = HOME, selected = 1))
    private var typed by mutableStateOf(TypedItem())
    private val typing = mutableListOf<Int>()
    private val selections = mutableListOf<Int>()
    private val ends = mutableListOf<RouteEnd>()

    @Test
    fun `GIVEN_a_waypoint_selected_WHEN_listed_THEN_its_row_alone_is_selected_and_says_its_measures`() {
        show()

        val result = row(FIRST).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)

        result shouldBeEqualTo listOf("400 m from the previous point", "altitude 30.5 m above home")
        row(FIRST).assertIsSelected()
        row(TAKE_OFF).assertIsNotSelected()
    }

    @Test
    fun `GIVEN_the_take_off_row_WHEN_tapped_THEN_its_item_is_selected`() {
        show()

        row(TAKE_OFF).performClick()
        val result = selections.toList()

        result shouldBeEqualTo listOf(0)
    }

    @Test
    fun `GIVEN_a_waypoint_out_of_sight_WHEN_it_is_selected_on_the_map_THEN_its_row_scrolls_into_sight`() {
        show()

        state = state.copy(selected = LAST_WAYPOINT)
        compose.waitForIdle()
        val result = row(LAST_WAYPOINT.toString())

        result.assertIsDisplayed().assertIsSelected()
    }

    @Test
    fun `GIVEN_the_selected_row_out_of_sight_WHEN_what_was_typed_is_refused_THEN_its_limits_come_into_sight`() {
        show()
        compose.onNodeWithTag(LIST).performScrollToIndex(LAST_WAYPOINT + 1)

        state = state.copy(refused = setOf(ItemField.ALTITUDE))
        compose.waitForIdle()
        val result = compose.onNodeWithText("From 2 to 120 m, up to 2 decimals", useUnmergedTree = true)

        result.assertIsDisplayed()
    }

    @Test
    fun `GIVEN_a_text_typed_and_scrolled_away_WHEN_its_item_is_selected_again_THEN_the_route_s_value_shows`() {
        show()
        altitude().performTextReplacement("77")
        typed = TypedItem(altitude = "77")
        // Done takes the focus away: a focused row is kept, however far the list scrolls.
        altitude().performImeAction()
        compose.onNodeWithTag(LIST).performScrollToIndex(LAST_WAYPOINT + 1)
        compose.waitForIdle()

        typed = TypedItem()
        state = state.copy(selected = LAST_WAYPOINT)
        compose.waitForIdle()
        state = state.copy(selected = 1)
        compose.waitForIdle()
        val result = altitude()

        result.assert(hasText("30.5"))
    }

    @Test
    fun `GIVEN_the_last_waypoint_selected_WHEN_its_altitude_is_typed_THEN_it_is_for_that_item`() {
        state = state.copy(selected = LAST_WAYPOINT)
        show()

        altitude().performTextReplacement("77")
        val result = typing.toList()

        result shouldBeEqualTo listOf(LAST_WAYPOINT)
    }

    @Test
    fun `GIVEN_the_end_WHEN_land_is_tapped_THEN_the_route_ends_in_a_land`() {
        state = state.copy(route = ROUTE.copy(items = ROUTE.items.take(2) + RouteItem.ReturnToLaunch))
        show()

        row("LAND").performClick()
        val result = ends.toList()

        result shouldBeEqualTo listOf(RouteEnd.LAND)
    }

    @Test
    fun `GIVEN_the_list_WHEN_shown_THEN_every_control_is_48_dp_high`() {
        state = state.copy(route = ROUTE.copy(items = ROUTE.items.take(2) + RouteItem.ReturnToLaunch))
        show()

        val result = listOf(TAKE_OFF, FIRST, "RTL", "LAND").filter { row(it).getUnclippedBoundsInRoot().height < 48.dp }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_waypoint_outside_the_geofence_WHEN_listed_THEN_it_says_so_with_its_number_under_its_row`() {
        state = state.copy(
            selected = null,
            violations = listOf(
                RouteViolation.OutsideGeofence(item = 2, distanceMetres = 567.2),
                RouteViolation.LegOutsideGeofence(from = 1, to = 2),
            ),
        )
        show()

        val result = compose.onNodeWithText("Waypoint 2 outside the geofence: 567 m > 500 m")

        val top = result.assertIsDisplayed().getUnclippedBoundsInRoot().top
        (row("2").getUnclippedBoundsInRoot().bottom <= top) shouldBeEqualTo true
        (top < row("3").getUnclippedBoundsInRoot().top) shouldBeEqualTo true
    }

    private fun show() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("en"))) {
                GcsTheme {
                    RouteItemList(
                        state = state,
                        typed = Typed(item = { typed }, settings = { null }),
                        actions = MissionActions(
                            onBack = {},
                            onDelete = {},
                            onEnd = { ends += it },
                            map = RouteMapActions(
                                onTap = { _, _ -> },
                                onSelect = { selections += it },
                                onMove = { _, _, _ -> },
                            ),
                            typing = TypingActions(
                                onTyping = { item, _, _ -> typing += item },
                                onHemisphere = { _, _ -> },
                                onApply = {},
                            ),
                            settings = SettingsActions(
                                onToggle = {},
                                onTyping = { _, _ -> },
                                onApply = {},
                                onSave = {},
                                onRoutes = {},
                                onUpload = {},
                            ),
                        ),
                        modifier = Modifier.testTag(LIST).size(width = 320.dp, height = 600.dp),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun altitude() = compose.onNode(hasSetTextAction() and hasText("Altitude (m)"))

    private fun row(text: String) = compose.onNode(hasClickAction() and hasText(text))

    private companion object {
        const val LIST = "list"
        const val TAKE_OFF = "Take off"
        const val FIRST = "1"
        const val LAST_WAYPOINT = 40
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)

        /** 400.0 m from home: tools/geo/route_reference.py. */
        val ROUTE = Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
                List(LAST_WAYPOINT) {
                    RouteItem.Waypoint(-35.3614594, 149.1690489, altitudeMetres = 30.5, holdSeconds = 0.0)
                } +
                RouteItem.ReturnToLaunch,
        )
    }
}
