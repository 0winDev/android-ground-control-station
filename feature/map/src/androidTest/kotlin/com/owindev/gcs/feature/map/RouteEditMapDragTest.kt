package com.owindev.gcs.feature.map

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeInRange
import org.junit.Rule
import org.junit.Test

/**
 * A waypoint dragged on the editor's map (REQ-061): it follows the finger while the camera stays, and a cancelled
 * drag puts it back. Names use underscores: DEX before API 30 (minSdk 26) refuses spaces in method names.
 */
class RouteEditMapDragTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var route by mutableStateOf(ROUTE)
    private var session by mutableStateOf(0)
    private val taps = mutableListOf<Pair<Double, Double>>()

    @Test
    fun `GIVEN_a_waypoint_WHEN_it_is_dragged_east_THEN_it_follows_the_finger`() {
        showRoute()
        val before = markerCentreX()

        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
            up()
        }
        compose.waitForIdle()
        val result = markerCentreX() - before

        result shouldBeInRange (STEPS * STEP_PX - TOLERANCE_PX)..(STEPS * STEP_PX + TOLERANCE_PX)
    }

    /** Typing a position gives the same route as dragging there: `MissionViewModelTest`. */
    @Test
    fun `GIVEN_where_a_waypoint_was_dragged_WHEN_the_route_gets_that_position_again_THEN_its_marker_goes_there`() {
        showRoute()
        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
            up()
        }
        compose.awaitMarkersPlaced(WAYPOINT)
        val draggedTo = route
        val dragged = markerCentreX()
        route = ROUTE
        compose.awaitMarkersPlaced(WAYPOINT)
        val before = markerCentreX()

        route = draggedTo
        compose.awaitMarkersPlaced(WAYPOINT)
        val result = markerCentreX()

        result shouldBeInRange (dragged - TOLERANCE_PX)..(dragged + TOLERANCE_PX)
        before shouldBeInRange (dragged - STEPS * STEP_PX - TOLERANCE_PX)..(dragged - STEPS * STEP_PX + TOLERANCE_PX)
    }

    @Test
    fun `GIVEN_a_waypoint_WHEN_its_drag_is_cancelled_THEN_it_is_back_where_it_was`() {
        showRoute()

        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
            cancel()
        }
        compose.waitForIdle()
        val result = route.items[WAYPOINT_ITEM]

        result shouldBeEqualTo ROUTE.items[WAYPOINT_ITEM]
    }

    @Test
    fun `GIVEN_a_waypoint_WHEN_it_is_dragged_THEN_the_map_adds_no_waypoint`() {
        showRoute()

        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
            up()
        }
        compose.waitForIdle()
        val result = taps.toList()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_no_home_WHEN_the_first_waypoint_is_dragged_THEN_the_camera_stays`() {
        route = ROUTE.copy(items = ROUTE.items.toMutableList().also { it.add(index = WAYPOINT_ITEM + 1, NORTH) })
        showRoute(home = null)
        val before = northBounds()

        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
        }
        compose.mainClock.advanceTimeBy(CAMERA_SETTLE_MS)
        compose.waitForIdle()
        val result = northBounds()

        result shouldBeEqualTo before
    }

    @Test
    fun `GIVEN_the_camera_on_home_WHEN_a_route_far_away_is_opened_THEN_its_first_waypoint_is_centred`() {
        showRoute()

        route = ROUTE.copy(items = ROUTE.items.take(WAYPOINT_ITEM) + FAR + ROUTE.items.takeLast(1))
        session += 1
        compose.mainClock.advanceTimeBy(CAMERA_SETTLE_MS)
        compose.awaitMarkersPlaced(WAYPOINT)
        val result = markerCentreX()

        val centre = compose.onRoot().fetchSemanticsNode().boundsInRoot.center.x
        result shouldBeInRange (centre - TOLERANCE_PX)..(centre + TOLERANCE_PX)
    }

    @Test
    fun `GIVEN_a_waypoint_held_WHEN_another_route_is_opened_THEN_the_drag_does_not_move_its_waypoint`() {
        showRoute()
        marker().performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
        }

        val other = ROUTE.copy(items = ROUTE.items.take(WAYPOINT_ITEM) + NORTH + ROUTE.items.takeLast(1))
        route = other
        session += 1
        compose.waitForIdle()
        compose.onRoot().performTouchInput {
            repeat(STEPS) { moveBy(Offset(STEP_PX, 0f)) }
            cancel()
        }
        compose.waitForIdle()
        val result = route

        result shouldBeEqualTo other
    }

    private fun showRoute(home: Home? = HOME) {
        compose.setContent {
            GcsTheme {
                RouteEditMap(
                    route = route,
                    home = home,
                    selected = null,
                    session = session,
                    violations = emptyList(),
                    onTap = { latitude, longitude -> taps += latitude to longitude },
                    onSelect = {},
                    onMove = { item, latitude, longitude ->
                        route = route.copy(
                            items = route.items.toMutableList().also {
                                it[item] =
                                    (it[item] as RouteItem.Waypoint).copy(latitude = latitude, longitude = longitude)
                            },
                        )
                    },
                )
            }
        }
        compose.awaitMarkersPlaced(WAYPOINT)
    }

    private fun northBounds(): Rect =
        compose.onNodeWithContentDescription(NORTH_WAYPOINT).fetchSemanticsNode().boundsInRoot

    private fun marker() = compose.onNodeWithContentDescription(WAYPOINT)

    private fun markerCentreX(): Float = marker().fetchSemanticsNode().boundsInRoot.center.x

    private companion object {
        const val CAMERA_SETTLE_MS = 3_000L
        const val WAYPOINT = "Waypoint 1, 30 m"
        const val NORTH_WAYPOINT = "Waypoint 2, 30 m"
        const val WAYPOINT_ITEM = 1
        const val STEPS = 10
        const val STEP_PX = 20f
        const val TOLERANCE_PX = 10f
        val HOME = Home(latitude = -35.3632621, longitude = 149.1652374, altitudeMsl = 584.0)
        val NORTH = RouteItem.Waypoint(
            latitude = -35.3620,
            longitude = 149.1640,
            altitudeMetres = 30.0,
            holdSeconds = 0.0,
        )
        val FAR = RouteItem.Waypoint(latitude = 40.0, longitude = -3.0, altitudeMetres = 30.0, holdSeconds = 0.0)
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(
                    latitude = -35.3632621,
                    longitude = 149.1640,
                    altitudeMetres = 30.0,
                    holdSeconds = 0.0,
                ),
                RouteItem.ReturnToLaunch,
            ),
        )
    }
}
