package com.owindev.gcs.feature.mission

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.owindev.gcs.core.designsystem.number.decimalText
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteLimits
import kotlin.math.roundToInt

/**
 * The selected item's values to type over (REQ-061). Nothing reaches the route until Apply or the keyboard's Done,
 * and then all of it or none: applied key by key, "200" would leave the route at 20 m.
 */
@Composable
internal fun ItemDetails(
    item: Int,
    value: RouteItem,
    typed: TypedItem,
    refused: Set<ItemField>,
    actions: TypingActions,
) {
    val altitudeMetres = when (value) {
        is RouteItem.TakeOff -> value.altitudeMetres
        is RouteItem.Waypoint -> value.altitudeMetres
        RouteItem.ReturnToLaunch, RouteItem.Land -> return
    }
    val waypoint = value as? RouteItem.Waypoint
    val locale = LocalConfiguration.current.locales[0]
    val focus = LocalFocusManager.current
    val firstRefused = ItemField.entries.firstOrNull { it in refused }
    val apply = {
        focus.clearFocus()
        actions.onApply(item)
    }
    Column(
        modifier = Modifier.padding(vertical = GcsTheme.spacing.chip),
        verticalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(GcsTheme.spacing.chip)) {
            NumberField(
                text = typed.altitude ?: decimalText(altitudeMetres, RouteLimits.ALTITUDE_DECIMALS, locale),
                onText = { actions.onTyping(item, ItemField.ALTITUDE, it) },
                label = R.string.mission_field_altitude,
                onDone = apply,
                modifier = Modifier.weight(1f).inSightWhen(firstRefused == ItemField.ALTITUDE),
                error = stringResource(
                    R.string.mission_refused_altitude,
                    RouteLimits.MIN_ALTITUDE_METRES.roundToInt(),
                    RouteLimits.MAX_ALTITUDE_METRES.roundToInt(),
                    RouteLimits.ALTITUDE_DECIMALS,
                ).takeIf { ItemField.ALTITUDE in refused },
            )
            if (waypoint != null) {
                NumberField(
                    text = typed.hold ?: decimalText(waypoint.holdSeconds, maxDecimals = 0, locale),
                    onText = { actions.onTyping(item, ItemField.HOLD, it) },
                    label = R.string.mission_field_hold,
                    onDone = apply,
                    modifier = Modifier.weight(1f).inSightWhen(firstRefused == ItemField.HOLD),
                    keyboard = KeyboardType.Number,
                    error = stringResource(
                        R.string.mission_refused_hold,
                        RouteLimits.MAX_HOLD_SECONDS.roundToInt(),
                    ).takeIf { ItemField.HOLD in refused },
                )
            }
        }
        if (waypoint != null) PositionFields(item, waypoint, typed, refused, actions, onDone = apply)
        OutlinedButton(
            onClick = apply,
            enabled = typed.unapplied,
            modifier = Modifier.fillMaxWidth().heightIn(min = GcsTheme.sizes.button),
        ) {
            Text(text = stringResource(R.string.mission_apply).uppercase())
        }
    }
}

/** Scrolls what it is on into sight once [refused], after the keyboard is gone: until then the field typed in stays. */
@Composable
internal fun Modifier.inSightWhen(refused: Boolean): Modifier {
    val requester = remember { BringIntoViewRequester() }
    val typing = keyboardShows()
    LaunchedEffect(refused, typing) {
        if (!refused || typing) return@LaunchedEffect
        // The field grows with its limits, so it is measured once it is laid out with them.
        withFrameNanos { }
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester)
}

@Composable
internal fun NumberField(
    text: String,
    onText: (String) -> Unit,
    @StringRes label: Int,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    keyboard: KeyboardType = KeyboardType.Decimal,
    error: String? = null,
) {
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        modifier = modifier,
        textStyle = GcsTheme.telemetryTypography.value,
        label = { Text(text = stringResource(label)) },
        supportingText = error?.let { { Text(text = it) } },
        isError = error != null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        singleLine = true,
    )
}
