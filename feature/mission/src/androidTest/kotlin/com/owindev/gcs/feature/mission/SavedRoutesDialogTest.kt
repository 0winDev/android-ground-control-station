package com.owindev.gcs.feature.mission

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The list of saved routes and what it asks (REQ-061, REQ-007). Names use underscores: DEX before API 30 (minSdk 26)
 * refuses spaces in method names.
 */
class SavedRoutesDialogTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var state by mutableStateOf(SavedRoutesState(routes = listOf(NORTH, SOUTH)))
    private val done = mutableListOf<RouteAction>()
    private var confirmed = 0

    @Test
    fun `GIVEN_saved_routes_WHEN_one_is_tapped_THEN_that_one_is_opened`() {
        show()

        control("South field").performClick()
        val result = done.toList()

        result shouldBeEqualTo listOf(RouteAction.Open(SOUTH))
    }

    @Test
    fun `GIVEN_saved_routes_WHEN_one_s_delete_is_tapped_THEN_that_one_is_deleted`() {
        show()

        compose.onNode(hasClickAction() and hasContentDescription("Delete South field")).performClick()
        val result = done.toList()

        result shouldBeEqualTo listOf(RouteAction.Delete(SOUTH))
    }

    @Test
    fun `GIVEN_saved_routes_WHEN_shown_THEN_each_says_its_waypoints_and_one_is_in_the_editor`() {
        show()

        val result = listOf(
            hasText("North field") and hasText("2 waypoints") and hasText("In the editor"),
            hasText("South field") and hasText("0 waypoints") and !hasText("In the editor"),
        ).map { compose.onAllNodes(it).fetchSemanticsNodes().size }

        result shouldBeEqualTo listOf(1, 1)
    }

    @Test
    fun `GIVEN_an_unreadable_storage_WHEN_shown_THEN_it_says_so_and_never_that_there_are_no_routes`() {
        state = SavedRoutesState(routes = emptyList(), unreadable = true)
        show()

        val result = compose.onNode(hasText(UNREADABLE, substring = true))

        result.assertExists()
        compose.onNode(hasText(EMPTY)).assertDoesNotExist()
    }

    @Test
    fun `GIVEN_routes_not_read_yet_WHEN_shown_THEN_it_does_not_say_there_are_none`() {
        state = SavedRoutesState(routes = null)
        show()

        val result = compose.onNode(hasText(EMPTY))

        result.assertDoesNotExist()
        control("NEW ROUTE").assertIsEnabled()
    }

    @Test
    fun `GIVEN_no_routes_WHEN_shown_THEN_it_says_so`() {
        state = SavedRoutesState(routes = emptyList())
        show()

        val result = compose.onNode(hasText(EMPTY))

        result.assertExists()
    }

    @Test
    fun `GIVEN_a_failed_delete_WHEN_shown_THEN_it_says_so_above_the_routes`() {
        state = state.copy(problem = RouteProblem.NOT_DELETED)
        show()

        val result = compose.onNode(hasText("Not deleted: the storage failed"))

        result.assertExists()
        control("North field").assertExists()
    }

    @Test
    fun `GIVEN_a_delete_WHEN_asked_THEN_a_double_tap_s_second_tap_is_not_a_yes`() {
        show()
        compose.mainClock.autoAdvance = false
        state = state.copy(asking = RouteAction.Delete(NORTH))
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MS)

        control("DELETE").assertIsNotEnabled().performClick()
        val early = confirmed
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MS)
        control("DELETE").performClick()
        val result = confirmed

        early shouldBeEqualTo 0
        result shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN_a_delete_WHEN_asked_THEN_it_names_the_route_and_says_the_editor_keeps_it_if_it_is_there`() {
        state = state.copy(asking = RouteAction.Delete(NORTH))
        show()
        compose.onNode(hasText("“North field”", substring = true)).assertExists()
        compose.onNode(hasText(KEPT)).assertExists()

        state = state.copy(asking = RouteAction.Delete(SOUTH))
        compose.waitForIdle()
        val result = compose.onNode(hasText("“South field”", substring = true))

        result.assertExists()
        compose.onNode(hasText(KEPT)).assertDoesNotExist()
    }

    @Test
    fun `GIVEN_changes_to_lose_WHEN_asked_THEN_it_says_so`() {
        state = state.copy(asking = RouteAction.Open(SOUTH))
        show()

        val result = compose.onNode(hasText("changes that are not saved", substring = true))

        result.assertExists()
        control("DISCARD").assertExists()
    }

    @Test
    fun `GIVEN_the_list_or_a_question_WHEN_shown_THEN_every_control_is_48_dp_high`() {
        show()
        val list = listOf("North field", "DELETE", "NEW ROUTE", "CLOSE").filter(::isSmall)

        state = state.copy(asking = RouteAction.New)
        compose.waitForIdle()
        val result = list + listOf("DISCARD", "CANCEL").filter(::isSmall)

        result shouldBeEqualTo emptyList()
    }

    private fun show() {
        compose.setContent {
            GcsTheme {
                SavedRoutesDialog(
                    state = state,
                    inEditor = NORTH.id,
                    actions = SavedRoutesActions(
                        onAction = { done += it },
                        onConfirm = { confirmed += 1 },
                        onCancel = {},
                        onClose = {},
                    ),
                )
            }
        }
        compose.waitForIdle()
    }

    private fun control(text: String) = compose.onNode(hasClickAction() and hasText(text))

    private fun isSmall(text: String) = compose.onAllNodes(hasClickAction() and hasText(text))[0]
        .getUnclippedBoundsInRoot().height < 48.dp

    private companion object {
        const val EMPTY = "No saved routes yet"
        const val UNREADABLE = "the saved routes cannot be read"
        const val KEPT = "It stays in the editor, not saved."
        const val DOUBLE_TAP_MS = 300L
        val NORTH = saved(id = 1, name = "North field", waypoints = 2)
        val SOUTH = saved(id = 2, name = "South field", waypoints = 0)

        fun saved(id: Long, name: String, waypoints: Int): SavedRoute {
            val new = RouteEditing.newRoute()
            val added = List(waypoints) { RouteItem.Waypoint(40.0, -3.0, altitudeMetres = 30.0, holdSeconds = 0.0) }
            val route = new.copy(items = new.items.take(1) + added + new.items.drop(1))
            return SavedRoute(RouteId(id), checkNotNull(RouteName.of(name)), route)
        }
    }
}
