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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import kotlin.math.roundToInt
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldBeGreaterThan
import org.junit.Rule
import org.junit.Test

/**
 * The route editor on a 360 × 640 dp phone in Spanish, upright and on its side (REQ-061), with its longest notes, home
 * from a recording and the route full, and its longest row, the last waypoint. Every text shows whole, inside the
 * screen, and the map keeps room. Names use underscores: DEX before API 30 refuses spaces in method names.
 */
class MissionPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var shownSize by mutableStateOf(Upright)
    private var typed by mutableStateOf(TypedItem())
    private var settings by mutableStateOf<TypedSettings?>(null)
    private var saved by mutableStateOf<SavedRoute?>(null)
    private var homeNote by mutableStateOf<HomeNote?>(HomeNote.RECORDING)
    private var violations by mutableStateOf(emptyList<RouteViolation>())
    private var upload by mutableStateOf<UploadStatus?>(null)
    private var refusedFields by mutableStateOf(emptySet<ItemField>())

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
    fun `GIVEN_every_violation_in_Spanish_on_either_phone_WHEN_shown_THEN_every_text_fits`() {
        homeNote = null
        violations = VIOLATIONS
        show(Upright)

        val result = listOf(Upright, OnItsSide).flatMap { size ->
            shownSize = size
            compose.waitForIdle()
            textsCut()
        }

        result shouldBeEqualTo emptyList()
        compose.onNodeWithText("Waypoint 158 fuera de la geovalla: 9999 m > 500 m").assertIsDisplayed()
    }

    @Test
    fun `GIVEN_each_home_note_in_Spanish_on_either_phone_WHEN_shown_THEN_every_text_fits`() {
        show(Upright)

        val result = listOf(Upright, OnItsSide).flatMap { size ->
            HomeNote.entries.flatMap { note ->
                shownSize = size
                homeNote = note
                compose.waitForIdle()
                textsCut()
            }
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_each_home_note_WHEN_shown_THEN_it_says_why_nothing_is_judged`() {
        show(Upright)

        val result = HOME_NOTES.filterNot { (note, text) ->
            homeNote = note
            compose.waitForIdle()
            compose.onAllNodesWithText(text).fetchSemanticsNodes().size == 1
        }

        result shouldBeEqualTo emptyMap()
    }

    @Test
    fun `GIVEN_a_route_wrong_as_a_whole_WHEN_shown_THEN_the_notes_say_so_and_why`() {
        homeNote = null
        violations = listOf(RouteViolation.GeofenceTooLarge)
        show(Upright)

        val result = compose.onNodeWithText("La geovalla mide más de 500 m")

        result.assertIsDisplayed()
        compose.onNodeWithText("Ruta no válida: mira la lista").assertIsDisplayed()
    }

    @Test
    fun `GIVEN_every_field_refused_in_Spanish_on_an_upright_phone_WHEN_shown_THEN_every_text_fits`() {
        show(Upright, refused = ItemField.entries.toSet())

        val result = textsCut()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_upload_that_left_a_partial_mission_on_either_phone_WHEN_shown_THEN_its_warning_fits_over_a_map`() {
        upload = UploadSamples.PARTIAL
        show(Upright)

        val result = listOf(Upright, OnItsSide).flatMap { size ->
            shownSize = size
            compose.waitForIdle()
            textsCut()
        }

        result shouldBeEqualTo emptyList()
        compose.onNodeWithText("No vueles SYS 1 en AUTO: vuelve a subir antes su ruta").assertIsDisplayed()
        mapBounds().height shouldBeGreaterThan 0f
    }

    @Test
    fun `GIVEN_a_refused_field_on_an_upright_phone_WHEN_shown_THEN_its_limits_are_whole_in_sight`() {
        show(Upright)

        val result = LIMITS.filterNot { (field, limits) -> limitsWholeInSight(field, limits) }

        result shouldBeEqualTo emptyMap()
    }

    @Test
    fun `GIVEN_a_refused_field_on_a_phone_on_its_side_WHEN_shown_THEN_its_limits_are_whole_in_sight`() {
        show(OnItsSide)

        val result = LIMITS.filterNot { (field, limits) -> limitsWholeInSight(field, limits) }

        result shouldBeEqualTo emptyMap()
    }

    @Test
    fun `GIVEN_a_latitude_refused_on_a_phone_on_its_side_WHEN_the_longitude_is_too_THEN_its_limits_stay_in_sight`() {
        show(OnItsSide)
        refusedFields = setOf(ItemField.LATITUDE)
        compose.waitForIdle()

        refusedFields = setOf(ItemField.LATITUDE, ItemField.LONGITUDE)
        compose.waitForIdle()
        val result = wholeInSight(LIMITS.getValue(ItemField.LATITUDE))

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_the_settings_refused_in_Spanish_on_an_upright_phone_WHEN_shown_THEN_every_text_fits`() {
        settings = TypedSettings(refused = SettingField.entries.toSet())
        show(Upright, selected = null)

        val result = textsCut()

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_refused_setting_on_either_phone_WHEN_shown_THEN_its_limits_are_whole_in_sight`() {
        show(Upright, selected = null)

        val result = listOf(Upright, OnItsSide).flatMap { size ->
            shownSize = size
            SETTING_LIMITS.filterNot { (field, limits) -> settingWholeInSight(field, limits) }.values
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_saved_route_WHEN_a_text_is_typed_THEN_the_header_says_it_is_not_saved`() {
        saved = SavedRoute(RouteId(1), LONGEST_NAME, fullRoute())
        show(Upright)
        compose.onNodeWithText(NOT_SAVED).assertDoesNotExist()

        typed = TypedItem(altitude = "77")
        compose.waitForIdle()
        val result = compose.onNodeWithText(NOT_SAVED)

        result.assertExists()
    }

    @Test
    fun `GIVEN_a_route_never_saved_WHEN_shown_THEN_the_header_says_it_is_not_saved`() {
        show(Upright)

        val result = compose.onNodeWithText(NOT_SAVED)

        result.assertExists()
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

    private fun show(size: DpSize, refused: Set<ItemField> = emptySet(), selected: Int? = WAYPOINTS) {
        shownSize = size
        refusedFields = refused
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
                            homeNote = homeNote,
                            violations = violations,
                            selected = selected,
                            full = true,
                            refused = refusedFields,
                            name = LONGEST_NAME,
                            saved = saved,
                            saveFailed = true,
                        ),
                        typed = Typed(item = { typed }, settings = { settings }),
                        actions = MissionActions(
                            onBack = {},
                            onDelete = {},
                            onEnd = {},
                            map = RouteMapActions(onTap = { _, _ -> }, onSelect = {}, onMove = { _, _, _ -> }),
                            typing = TypingActions(
                                onTyping = { _, _, _ -> },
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
                        map = { _, _ -> Box(modifier = Modifier.fillMaxSize().testTag(MAP)) },
                        uploadLine = { upload?.let { UploadLine(it, onClick = {}) } },
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    /** Refuses [field] alone. */
    private fun limitsWholeInSight(field: ItemField, limits: String): Boolean {
        refusedFields = emptySet()
        compose.waitForIdle()
        refusedFields = setOf(field)
        compose.waitForIdle()
        return wholeInSight(limits)
    }

    /** Refuses [field] alone. */
    private fun settingWholeInSight(field: SettingField, limits: String): Boolean {
        settings = null
        compose.waitForIdle()
        settings = TypedSettings(refused = setOf(field))
        compose.waitForIdle()
        return wholeInSight(limits)
    }

    /** What the list cuts off is shorter in the root than it was laid out. */
    private fun wholeInSight(limits: String): Boolean {
        val text = compose.onNodeWithText(limits, useUnmergedTree = true).fetchSemanticsNode()
        return text.boundsInRoot.height.roundToInt() == text.size.height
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
        const val NOT_SAVED = "Sin guardar"
        const val WAYPOINTS = 158
        const val LONGEST_ALTITUDE = 119.95
        const val STEP_DEGREES = 0.0001
        const val MIN_MAP_SHARE = 0.4f
        const val BESIDE_MAP_SHARE = 0.8f

        /** A 360 × 640 dp phone less its system bars, upright and on its side. */
        val Upright = DpSize(width = 360.dp, height = 564.dp)
        val OnItsSide = DpSize(width = 640.dp, height = 336.dp)
        val VIOLATIONS = listOf(
            RouteViolation.LastNotReturnOrLand(WAYPOINTS),
            RouteViolation.MisplacedEnd(WAYPOINTS),
            RouteViolation.AltitudeOutOfRange(WAYPOINTS),
            RouteViolation.HoldOutOfRange(WAYPOINTS),
            RouteViolation.OutsideGeofence(WAYPOINTS, distanceMetres = 9_999.0),
        )
        val HOME_NOTES = mapOf(
            HomeNote.UNKNOWN to "No se puede validar: home desconocido",
            HomeNote.RECORDING to "No se puede validar: home de una grabación, no de un vehículo en vivo",
            HomeNote.LINK_LOST to "No se puede validar: último home recibido, enlace perdido",
            HomeNote.STALE to "No se puede validar: home sin recibir desde hace más de 3 s",
        )
        val LIMITS = mapOf(
            ItemField.ALTITUDE to "De 2 a 120 m, hasta 2 decimales",
            ItemField.HOLD to "Segundos enteros, solo cifras, hasta 65535",
            ItemField.LATITUDE to "Sin signo, hasta 90° y 7 decimales",
            ItemField.LONGITUDE to "Sin signo, hasta 180° y 7 decimales",
        )
        val SETTING_LIMITS = mapOf(
            SettingField.NAME to "Escribe un nombre de 1 a 64 caracteres",
            SettingField.RADIUS to "Más de 0, hasta 500 m y 2 decimales",
        )
        val LONGEST_NAME =
            checkNotNull(RouteName.of("Inspección de la línea eléctrica del valle norte, tramo segundo"))
        val HasText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
    }
}
