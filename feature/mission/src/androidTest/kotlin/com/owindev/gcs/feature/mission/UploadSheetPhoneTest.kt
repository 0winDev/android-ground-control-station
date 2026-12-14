package com.owindev.gcs.feature.mission

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.then
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/**
 * The upload's sheet on a 360 × 640 dp phone in Spanish, upright and on its side (REQ-057), with the longest route
 * name. Names use underscores: DEX before API 30 refuses spaces in method names.
 */
class UploadSheetPhoneTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    private var shownSize by mutableStateOf(Upright)
    private var sheet by mutableStateOf<UploadSheet>(UploadSheet.Status)
    private var status by mutableStateOf<UploadStatus?>(null)
    private val confirmed = mutableListOf<UploadKey>()
    private val dismissed = mutableListOf<UploadStatus>()
    private var stops = 0

    @Test
    fun `GIVEN_each_sheet_in_Spanish_on_either_phone_WHEN_shown_THEN_every_text_fits`() {
        show()

        val result = listOf(Upright, OnItsSide).flatMap { size ->
            SHEETS.flatMap { (shown, with) ->
                shownSize = size
                sheet = shown
                status = with
                compose.waitForIdle()
                textsCut()
            }
        }

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_an_offer_WHEN_confirmed_by_the_accessibility_action_THEN_it_names_the_route_and_the_vehicle`() {
        sheet = OFFER
        show()

        val result = slideActions().single()
        compose.runOnIdle { result.action() }

        result.label shouldBeEqualTo "Desliza para subir ${UploadSamples.NAME.text} · SYS 1"
        confirmed shouldBeEqualTo listOf(OFFER.key)
    }

    @Test
    fun `GIVEN_a_closed_gate_WHEN_shown_THEN_it_says_why_and_nothing_can_confirm_it`() {
        sheet = OFFER.copy(refusal = ARMED)
        show()

        val result = slideActions()

        result shouldBeEqualTo emptyList()
        // The slide clears its semantics: its reason is read as its state.
        compose.onNode(hasState("No se puede subir ahora: el vehículo está armado")).assertExists()
    }

    @Test
    fun `GIVEN_a_running_upload_WHEN_stop_is_tapped_THEN_it_stops`() {
        status = UploadStatus(UploadSamples.RUNNING)
        show()

        tap("DETENER LA SUBIDA")
        val result = stops

        result shouldBeEqualTo 1
        compose.onNodeWithText("Subiendo: ítem 158 de 160").assertIsDisplayed()
    }

    @Test
    fun `GIVEN_an_upload_already_failing_WHEN_shown_THEN_there_is_nothing_to_stop_or_dismiss`() {
        status = UploadStatus(UploadSamples.RUNNING.copy(progress = UploadProgress.Clearing))
        show()

        val result = compose.onNodeWithText("DETENER LA SUBIDA")

        result.assertDoesNotExist()
        compose.onNodeWithText(DISMISS).assertDoesNotExist()
    }

    @Test
    fun `GIVEN_a_result_WHEN_dismissed_THEN_the_one_shown_is_handed_back`() {
        val stopped = UploadStatus(UploadSamples.notSent(NotSentReason.StoppedByOperator))
        status = stopped
        show()

        tap(DISMISS)
        val result = dismissed

        result shouldBeEqualTo listOf(stopped)
    }

    @Test
    fun `GIVEN_a_partial_mission_alone_or_before_a_refusal_WHEN_shown_THEN_its_warning_cannot_be_dismissed`() {
        show()

        val result = listOf(UploadSamples.PARTIAL, NOT_SENT).map {
            status = it
            compose.waitForIdle()
            compose.onAllNodesWithText(DISMISS).fetchSemanticsNodes().size
        }

        result shouldBeEqualTo listOf(0, 0)
        compose.onNodeWithText("CERRAR").assertExists()
    }

    private fun show() {
        compose.setContent {
            DeviceConfigurationOverride(
                DeviceConfigurationOverride.ForcedSize(shownSize) then
                    DeviceConfigurationOverride.Locales(LocaleList("es")),
            ) {
                GcsTheme {
                    Surface {
                        Box(modifier = Modifier.fillMaxSize()) {
                            UploadSheetContent(
                                sheet = sheet,
                                status = status,
                                actions = UploadActions(
                                    onConfirm = { confirmed += it },
                                    onStop = { stops += 1 },
                                    onDismiss = { dismissed += it },
                                ),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        compose.onNode(hasClickAction() and hasText(text)).performScrollTo()
            .performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun slideActions() = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        .fetchSemanticsNodes()
        .flatMap { it.config[SemanticsActions.CustomActions] }

    private fun hasState(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    /** As in [MissionPhoneTest], but a sheet scrolls: only its sides can cut a text. */
    private fun textsCut(): List<String> {
        val right = compose.onRoot().fetchSemanticsNode().boundsInRoot.right
        return compose.onAllNodes(HasText, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .mapNotNull { node -> node.layout()?.let { node to it } }
            .filter { (node, layout) -> layout.size.width == 0 || layout.cut() || node.boundsInRoot.right > right }
            .map { (_, layout) -> layout.layoutInput.text.text }
    }

    private fun TextLayoutResult.cut(): Boolean {
        val text = layoutInput.text.text
        return getLineEnd(lineCount - 1) < text.length ||
            (0 until lineCount).any { line -> isLineEllipsized(line) || text.brokenAt(getLineEnd(line)) }
    }

    private fun String.brokenAt(end: Int): Boolean =
        end < length && !this[end - 1].isWhitespace() && !this[end].isWhitespace()

    private fun SemanticsNode.layout(): TextLayoutResult? {
        val layouts = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.firstOrNull()
    }

    private companion object {
        const val DISMISS = "LEÍDO, QUITAR ESTE AVISO"

        /** A 360 × 640 dp phone less its system bars, upright and on its side. */
        val Upright = DpSize(width = 360.dp, height = 564.dp)
        val OnItsSide = DpSize(width = 640.dp, height = 336.dp)
        val ARMED = UploadNotSentReason.Refused(NotSentReason.Armed)
        val OFFER = UploadSheet.Offer(
            route = UploadSamples.ROUTE,
            name = UploadSamples.NAME,
            unsaved = true,
            key = UploadKey(UploadSamples.KEY, UploadSamples.ROUTE, UploadSamples.NAME),
            refusal = null,
        )
        val NOT_SENT = UploadStatus(
            upload = (UploadSamples.PARTIAL.upload as UploadState.Ended).let { partial ->
                UploadSamples.notSent(
                    NotSentReason.VehicleStateStale,
                ).copy(earlier = listOf(partial, partial.copy(key = CommandKey(SystemId(2), connection = 1))))
            },
            refused = RefusedUpload(checkNotNull(OFFER.key), ARMED),
            readBack = Words(R.string.mission_read_not_read),
            otherConnection = true,
        )
        val SHEETS: List<Pair<UploadSheet, UploadStatus?>> = listOf(
            OFFER to null,
            OFFER.copy(refusal = UploadNotSentReason.Refused(NotSentReason.VehicleStateStale)) to null,
            OFFER.copy(key = null) to null,
            UploadSheet.Status to UploadStatus(UploadSamples.RUNNING),
            UploadSheet.Status to UploadSamples.PARTIAL,
            UploadSheet.Status to NOT_SENT,
        )
        val HasText = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
    }
}
