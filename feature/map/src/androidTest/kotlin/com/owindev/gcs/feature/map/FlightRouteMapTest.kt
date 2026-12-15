package com.owindev.gcs.feature.map

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The route on the flight map (REQ-060): its waypoints are numbered, say their progress and cannot be acted on. Names
 * use underscores: DEX before API 30 (minSdk 26) refuses spaces in method names.
 */
class FlightRouteMapTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    @Test
    fun `GIVEN_a_route_WHEN_reading_the_flight_map_THEN_its_waypoint_cannot_be_clicked`() {
        showMap(MapUiState(route = ROUTE), WAYPOINT)

        val result = compose.onAllNodes(hasContentDescription(WAYPOINT)).fetchSemanticsNodes().single()

        SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick).matches(result) shouldBeEqualTo false
    }

    @Test
    fun `GIVEN_stale_progress_at_the_second_waypoint_WHEN_reading_the_map_THEN_each_says_how_it_stands`() {
        val state = MapUiState(route = ROUTE, progress = MapProgress(current = 3, staleAge = 5.seconds))
        showMap(state, COMPLETED)

        val result = listOf(COMPLETED, CURRENT).map {
            compose.onAllNodes(hasContentDescription(it)).fetchSemanticsNodes().size
        }

        result shouldBeEqualTo listOf(1, 1)
    }

    private fun showMap(state: MapUiState, awaited: String) {
        compose.setContent {
            GcsTheme {
                MapContent(state = state, viewportInsets = PaddingValues(0.dp), onMapPan = {}, onRecenter = {})
            }
        }
        compose.waitUntil(timeoutMillis = TIMEOUT_MILLIS) {
            compose.onAllNodes(hasContentDescription(awaited)).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private companion object {
        const val WAYPOINT = "Waypoint 1, 30 m"
        const val COMPLETED = "Waypoint 1, 30 m, completed, 5 s ago"
        const val CURRENT = "Waypoint 2, 30 m, current item, 5 s ago"
        const val TIMEOUT_MILLIS = 15_000L
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(latitude = -35.3620, longitude = 149.1660, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.Waypoint(latitude = -35.3640, longitude = 149.1640, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
