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
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The route on the flight map (REQ-060): its waypoints are numbered and cannot be acted on. Names use underscores:
 * DEX before API 30 (minSdk 26) refuses spaces in method names.
 */
class FlightRouteMapTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    @Test
    fun `GIVEN_a_route_WHEN_reading_the_flight_map_THEN_its_waypoint_cannot_be_clicked`() {
        compose.setContent {
            GcsTheme {
                MapContent(
                    state = MapUiState(route = ROUTE),
                    viewportInsets = PaddingValues(0.dp),
                    onMapPan = {},
                    onRecenter = {},
                )
            }
        }
        compose.waitUntil(timeoutMillis = TIMEOUT_MILLIS) {
            compose.onAllNodes(hasContentDescription(WAYPOINT)).fetchSemanticsNodes().isNotEmpty()
        }

        val result = compose.onAllNodes(hasContentDescription(WAYPOINT)).fetchSemanticsNodes().single()

        SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick).matches(result) shouldBeEqualTo false
    }

    private companion object {
        const val WAYPOINT = "Waypoint 1, 30 m"
        const val TIMEOUT_MILLIS = 15_000L
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(latitude = -35.3620, longitude = 149.1660, altitudeMetres = 30.0, holdSeconds = 0.0),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
