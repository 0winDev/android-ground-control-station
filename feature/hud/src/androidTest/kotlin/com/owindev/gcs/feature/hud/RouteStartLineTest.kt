package com.owindev.gcs.feature.hud

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.Locales
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.then
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteVerdict
import com.owindev.gcs.core.domain.route.RouteViolation
import com.owindev.gcs.core.domain.vehicle.FlightMode
import com.owindev.gcs.core.domain.vehicle.command.NotSentReason
import com.owindev.gcs.core.domain.vehicle.command.VehicleCommand
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.Rule
import org.junit.Test

/** Why the route cannot start, on the flight screen (REQ-060): never at the cost of RTL and land (REQ-050). */
class RouteStartLineTest {

    @get:Rule
    val compose: ComposeContentTestRule = createComposeRule()

    @Test
    fun `GIVEN_a_route_that_cannot_start_WHEN_connected_THEN_the_screen_says_where_and_why`() {
        show(CONNECTED, CommandsUiState(BAR, startOffer = NOT_ARMED))

        val result = linesStarting("La ruta no puede arrancar en SYS 1: no está armado · $LONGEST_NAME".take(WHY))

        result shouldBeEqualTo 1
    }

    @Test
    fun `GIVEN_a_route_that_cannot_start_WHEN_the_link_is_lost_THEN_nothing_is_said_of_it`() {
        show(LOST, CommandsUiState(BAR, startOffer = NOT_ARMED))

        val result = linesStarting("La ruta no puede arrancar")

        result shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN_the_longest_reason_on_a_phone_on_its_side_WHEN_connected_THEN_RTL_and_land_are_whole`() {
        show(CONNECTED, CommandsUiState(BAR, feedback = ARMED, startOffer = LONGEST))

        val result = cut("RTL", "Aterrizar")

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_font_scale_of_1_3_and_every_line_on_its_side_WHEN_connected_THEN_the_start_line_gives_way`() {
        show(CONNECTED, CommandsUiState(BAR, feedback = ARMED, refusal = ARMED, startOffer = LONGEST), LARGE_FONT)

        val result = linesStarting("La ruta no puede arrancar")

        result shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN_the_longest_reason_at_a_font_scale_of_1_3_WHEN_on_its_side_THEN_RTL_and_land_are_whole`() {
        show(CONNECTED, CommandsUiState(BAR, feedback = ARMED, startOffer = LONGEST), LARGE_FONT)

        val result = cut("RTL", "Aterrizar")

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_route_that_can_start_at_a_font_scale_of_1_3_WHEN_on_its_side_THEN_every_button_is_whole`() {
        show(CONNECTED, CommandsUiState(BAR, feedback = ARMED, startOffer = READY), LARGE_FONT)

        val result = cut("RTL", "Aterrizar") to startButtonHeight()

        result.first shouldBeEqualTo emptyList()
        (result.second >= TOUCH_TARGET - ROUNDING) shouldBeEqualTo true
    }

    @Test
    fun `GIVEN_a_start_accepted_but_not_shown_armed_WHEN_on_its_side_THEN_RTL_and_land_are_whole`() {
        show(CONNECTED, CommandsUiState(BAR, feedback = ACCEPTED_NOT_ARMED, startOffer = NOT_ARMED), LARGE_FONT)

        val result = cut("RTL", "Aterrizar")

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN_a_route_held_by_more_than_the_preflight_WHEN_connected_THEN_there_is_no_start_button`() {
        show(CONNECTED, CommandsUiState(BAR, startOffer = NOT_ARMED))

        val result = startButton().size

        result shouldBeEqualTo 0
    }

    @Test
    fun `GIVEN_the_start_button_WHEN_tapped_THEN_it_only_asks_for_the_start`() {
        val asked = mutableListOf<VehicleCommand>()
        show(CONNECTED, CommandsUiState(BAR, startOffer = READY), actions = CommandActions(onRequest = asked::add))

        compose.onNodeWithText(START).performClick()

        asked shouldBeEqualTo listOf(VehicleCommand.START_ROUTE)
    }

    private fun startButton() = compose.onAllNodesWithText(START).fetchSemanticsNodes()

    /** In the node's own density: ForcedSize lowers it on a screen too small for the size. */
    private fun startButtonHeight(): Dp = startButton().single().run {
        with(layoutInfo.density) { boundsInRoot.height.toDp() }
    }

    private fun show(
        state: HudUiState,
        commands: CommandsUiState,
        fontScale: Float = 1f,
        actions: CommandActions = CommandActions(),
    ) {
        compose.setContent {
            OnItsSide(fontScale) {
                GcsTheme {
                    HudContent(state = state, onAcknowledgeAlert = {}, commands = commands, commandActions = actions)
                }
            }
        }
        compose.waitForIdle()
    }

    @Composable
    private fun OnItsSide(fontScale: Float, content: @Composable () -> Unit) = DeviceConfigurationOverride(
        DeviceConfigurationOverride.ForcedSize(DpSize(width = 640.dp, height = 300.dp)) then
            DeviceConfigurationOverride.FontScale(fontScale) then
            DeviceConfigurationOverride.Locales(LocaleList("es")),
        content,
    )

    private fun linesStarting(text: String): Int =
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    /** Empty when each of [commands] has its whole button on screen; otherwise, where it is. */
    private fun cut(vararg commands: String): List<String> = commands.mapNotNull { command ->
        val button = compose.onNodeWithContentDescription(command).fetchSemanticsNode()
        val shown = button.boundsInRoot
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val glove = with(button.layoutInfo.density) { GLOVE.toPx() }
        val whole = shown.bottom <= screen.bottom && abs(shown.height - button.size.height) <= 1f &&
            shown.height >= glove - 1f
        "$command at $shown, ${button.size} of $glove in $screen".takeUnless { whole }
    }

    private companion object {
        const val LARGE_FONT = 1.3f
        const val WHY = 60
        const val START = "INICIAR RUTA"
        val TOUCH_TARGET = 48.dp
        val ROUNDING = 1.dp
        val GLOVE = 72.dp
        val LONGEST_NAME = "n".repeat(64)
        val VEHICLE = VehicleStatus(systemId = 1, flightMode = FlightMode.Named("Loiter"), armed = true)
        val CONNECTED = HudUiState.Connected(
            vehicle = VEHICLE,
            port = 14550,
            datagramCount = 42L,
            otherVehicles = emptyList(),
            linkUnstable = false,
        )
        val LOST = HudUiState.LinkLost(VEHICLE, sinceLastHeartbeat = 5.seconds, otherVehicles = emptyList())
        val BAR = CommandBar(
            ground = OfferedCommand(VehicleCommand.TAKE_OFF),
            returnToLaunch = OfferedCommand(VehicleCommand.RETURN_TO_LAUNCH),
            land = OfferedCommand(VehicleCommand.LAND),
        )
        val ARMED = CommandFeedback(
            VehicleCommand.ARM,
            CommandStatus.Ended(
                CommandMessage(
                    R.string.hud_command_accepted,
                    listOf(TextArg(R.string.hud_command_arm)),
                    CommandMessage.Level.NOMINAL,
                ),
            ),
        )
        val ACCEPTED_NOT_ARMED = CommandFeedback(
            VehicleCommand.START_ROUTE,
            CommandStatus.Ended(
                CommandMessage(
                    R.string.hud_command_accepted_not_armed,
                    listOf(TextArg(R.string.hud_command_start_route)),
                    CommandMessage.Level.EMERGENCY,
                ),
            ),
        )
        val READY = StartOffer(LONGEST_NAME, systemId = 1, hold = null)
        val NOT_ARMED = refusedFor(NotSentReason.NotArmed)
        val LONGEST = refusedFor(
            NotSentReason.RouteNotValidNow(
                RouteVerdict.Invalid(
                    listOf(RouteViolation.LegOutsideGeofence(98, to = 99), RouteViolation.Empty),
                ),
            ),
        )

        fun refusedFor(reason: NotSentReason) =
            StartOffer(LONGEST_NAME, systemId = 1, StartHold.NotSent(reason, otherPending = false))
    }
}
