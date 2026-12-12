package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeGreaterThan
import org.junit.Rule
import org.junit.Test

/**
 * The route editor on a 360 × 640 dp phone in Spanish, upright and on its side (REQ-061), with its longest notes, home
 * unknown and the route full, and its longest row, the last waypoint. Every text shows whole, inside the screen, and
 * the map keeps room. Names use underscores: DEX before API 30 refuses spaces in method names.
 */
class MissionPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var shownSize by mutableStateOf(Upright)
    private var typed by mutableStateOf(TypedItem())

    @Test
    fun `GIVEN_a_full_route_without_home_in_Spanish_on_an_upright_phone_WHEN_shown_THEN_every_text_fits`() {
        show(Upright)

        val result = textsCut()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_full_route_without_home_in_Spanish_on_a_phone_on_its_side_WHEN_shown_THEN_every_text_fits`() {
        show(OnItsSide)

        val result = textsCut()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_upright_phone_WHEN_shown_THEN_the_map_keeps_two_fifths_of_the_height`() {
        show(Upright)

        val result = mapBounds().height / compose.onRoot().fetchSemanticsNode().boundsInRoot.height

        result shouldBeGreaterThan MIN_MAP_SHARE
    }

    @Test
    fun `GIVEN_a_phone_on_its_side_WHEN_shown_THEN_the_map_is_beside_the_panel`() {
        show(OnItsSide)

        val result = mapBounds().height / compose.onRoot().fetchSemanticsNode().boundsInRoot.height

        result shouldBeGreaterThan BESIDE_MAP_SHARE
    }

    @Test
    fun `GIVEN_every_field_refused_in_Spanish_on_an_upright_phone_WHEN_shown_THEN_every_text_fits`() {
        show(Upright, refused = ItemField.entries.toSet())

        val result = textsCut()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_altitude_typed_on_an_upright_phone_WHEN_it_is_turned_THEN_the_text_stays`() {
        typed = TypedItem(altitude = "77")
        show(Upright)

        shownSize = OnItsSide
        compose.waitForIdle()
        val result = compose.onNode(hasSetTextAction() and hasText("77"))

        result.assertExists()
    }

    private fun show(size: DpSize, refused: Set<ItemField> = emptySet()) {
        shownSize = size
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(shownSize) then
                    DeviceConfigurationOverride.Locales(LocaleList(SPANISH)),
            ) {
                GcsTheme {
                    MissionContent(
                        state = MissionUiState(
                            route = fullRoute(),
                            home = null,
                            selected = WAYPOINTS,
                            full = true,
                            refused = refused,
                        ),
                        typed = { typed },
                        actions = MissionActions(
                            onBack = {},
                            onDelete = {},
                            onEnd = {},
                            map = RouteMapActions(onTap = { _, _ -> }, onSelect = {}, onMove = { _, _, _ -> }),
                            onTyping = { _, _, _ -> },
                            onApply = {},
                        ),
                        map = { _, _ -> Box(modifier = Modifier.fillMaxSize().testTag(MAP)) },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private fun mapBounds(): Rect = compose.onNodeWithTag(MAP).fetchSemanticsNode().boundsInRoot

    /**
     * The texts squeezed to nothing, ellipsised, broken inside a word or running past the screen's edge.
     * `hasVisualOverflow` cannot tell: it compares a single line with the width offered, not the one it needs.
     */
    private fun textsCut(): List<String> {
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        return compose.onAllNodes(HasText, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node -> node.layout()?.let { node to it } }
            .filter { (node, layout) ->
                layout.size.width == 0 || layout.cut() || node.boundsInRoot.right > root.right ||
                    node.boundsInRoot.bottom > root.bottom
            }
            .map { (_, layout) -> layout.layoutInput.text.text }
    }

    private fun TextLayoutResult.cut(): Boolean {
        val text = layoutInput.text.text
        return (0 until lineCount).any { line ->
            isLineEllipsized(line) || text.brokenAt(getLineEnd(line))
        }
    }

    private fun String.brokenAt(end: Int): Boolean =
        end < length && !this[end - 1].isWhitespace() && !this[end].isWhitespace()

    private fun SemanticsNode.layout(): TextLayoutResult? {
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.firstOrNull()
    }

    /** The highest waypoints, the last one over 10 km away: the longest altitude and leg on one row. */
    private fun fullRoute() = Route(
        items = listOf(RouteItem.TakeOff(altitudeMetres = 10.0)) +
            (1..WAYPOINTS).map { index ->
                RouteItem.Waypoint(
                    latitude = if (index == WAYPOINTS) 1.0 else index * STEP_DEGREES,
                    longitude = 0.0,
                    altitudeMetres = LONGEST_ALTITUDE,
                    holdSeconds = 0.0,
                )
            } +
            RouteItem.ReturnToLaunch,
    )

    private companion object {
        const val SPANISH = "es"
        const val MAP = "map"
        const val WAYPOINTS = 158
        const val LONGEST_ALTITUDE = 119.95
        const val STEP_DEGREES = 0.0001
        const val MIN_MAP_SHARE = 0.4f
        const val BESIDE_MAP_SHARE = 0.8f

        /** A 360 × 640 dp phone less its system bars, upright and on its side. */
        val Upright = DpSize(width = 360.dp, height = 564.dp)
        val OnItsSide = DpSize(width = 640.dp, height = 336.dp)
        val HasText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
    }
}
