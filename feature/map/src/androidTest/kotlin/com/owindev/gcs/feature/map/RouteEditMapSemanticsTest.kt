package com.owindev.gcs.feature.map

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.intl.LocaleList
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * What TalkBack hears and can do with a route's waypoints on the editor's map (REQ-061): each says its number and
 * its exact altitude, here in Spanish, whether it is the one selected, and selects itself on a click. Names use
 * underscores: DEX before API 30 (minSdk 26) refuses spaces in method names.
 */
class RouteEditMapSemanticsTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private val selectedItems = mutableListOf<Int>()

    @Test
    fun `GIVEN_the_second_waypoint_selected_WHEN_reading_it_THEN_it_is_selected_and_clickable`() {
        showRoute(selected = SECOND_WAYPOINT_ITEM)

        val result = marker(SECOND_WAYPOINT).fetchSemanticsNode()

        SemanticsMatcher.expectValue(SemanticsProperties.Selected, true).matches(result) shouldBeEqualTo true
        SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick).matches(result) shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_the_second_waypoint_selected_WHEN_reading_the_first_THEN_it_is_not_selected`() {
        showRoute(selected = SECOND_WAYPOINT_ITEM)

        val result = marker(FIRST_WAYPOINT).fetchSemanticsNode()

        SemanticsMatcher.expectValue(SemanticsProperties.Selected, false).matches(result) shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_route_WHEN_the_first_waypoint_is_clicked_THEN_its_item_is_selected`() {
        showRoute(selected = null)

        marker(FIRST_WAYPOINT).performClick()
        compose.waitForIdle()
        val result = selectedItems.toList()

        result shouldBeEqualTo listOf(FIRST_WAYPOINT_ITEM)
    }

    private fun showRoute(selected: Int?) {
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.Locales(LocaleList("es"))) {
                GcsTheme {
                    RouteEditMap(
                        route = ROUTE,
                        home = HOME,
                        selected = selected,
                        onTap = { _, _ -> },
                        onSelect = { selectedItems += it },
                        onMove = { _, _, _ -> },
                    )
                }
            }
        }
        awaitMarkersPlaced()
    }

    /** The map places its markers in real time, not the test's clock: until then they sit in its corner or move. */
    private fun awaitMarkersPlaced() {
        var corners = emptyList<Offset>()
        var stillSince = SystemClock.uptimeMillis()
        compose.waitUntil(
            conditionDescription = "both waypoints placed by the map: out of its corner and still for $STILL_MS ms",
            timeoutMillis = MAP_TIMEOUT_MS,
        ) {
            val now = markerCorners()
            if (now != corners) {
                corners = now
                stillSince = SystemClock.uptimeMillis()
            }
            val placed = now.size == WAYPOINTS && Offset.Zero !in now
            placed && SystemClock.uptimeMillis() - stillSince >= STILL_MS
        }
    }

    private fun markerCorners(): List<Offset> = listOf(FIRST_WAYPOINT, SECOND_WAYPOINT)
        .flatMap { compose.onAllNodes(hasContentDescription(it)).fetchSemanticsNodes() }
        .map { it.positionInRoot }

    private fun marker(description: String): SemanticsNodeInteraction =
        compose.onNodeWithContentDescription(description)

    private companion object {
        const val MAP_TIMEOUT_MS = 15_000L
        const val STILL_MS = 300L
        const val WAYPOINTS = 2
        const val FIRST_WAYPOINT = "Waypoint 1, 30 m"
        const val SECOND_WAYPOINT = "Waypoint 2, 45,5 m"
        const val FIRST_WAYPOINT_ITEM = 1
        const val SECOND_WAYPOINT_ITEM = 2
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(latitude = -35.3620, longitude = 149.1660, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.Waypoint(latitude = -35.3640, longitude = 149.1640, altitudeMetres = 45.5, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
