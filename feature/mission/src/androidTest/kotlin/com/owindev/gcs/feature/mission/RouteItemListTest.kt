package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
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
    private val selections = mutableListOf<Int>()
    private val ends = mutableListOf<RouteEnd>()

    @Test
    fun `GIVEN_a_waypoint_selected_WHEN_listed_THEN_its_row_alone_is_selected_and_says_its_measures`() {
        show()

        val result = row(FIRST).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)

        result shouldBeEqualTo listOf("400 m from the previous point", "altitude 30 m above home")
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

    private fun show() {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("en"))) {
                GcsTheme {
                    RouteItemList(
                        state = state,
                        onSelect = { selections += it },
                        onEnd = { ends += it },
                        modifier = Modifier.size(width = 320.dp, height = 240.dp),
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun row(text: String) = compose.onNode(hasClickAction() and hasText(text))

    private companion object {
        const val TAKE_OFF = "Take off"
        const val FIRST = "1"
        const val LAST_WAYPOINT = 40
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)

        /** 400.0 m from home: tools/geo/route_reference.py. */
        val ROUTE = Route(
            items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
                List(LAST_WAYPOINT) {
                    RouteItem.Waypoint(-35.3614594, 149.1690489, altitudeMetres = 30.0, holdSeconds = 0.0)
                } +
                RouteItem.ReturnToLaunch,
        )
    }
}
