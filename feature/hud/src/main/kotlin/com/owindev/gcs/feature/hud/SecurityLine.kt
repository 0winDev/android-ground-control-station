package com.owindev.gcs.feature.hud

import androidx.annotation.StringRes
import com.owindev.gcs.core.domain.alert.AlertLevel
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurity
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus

/** One thing the HUD says of the link's signatures below the chip (REQ-068). */
internal data class SecurityLine(@param:StringRes val text: Int, val level: AlertLevel = AlertLevel.CAUTION)

/**
 * What to say of [security] while the HUD shows [state], decided apart from Compose so it can be tested. With the link
 * lost it is one short line, so that it never takes the emergency's room (REQ-017).
 */
internal fun securityLinesOf(security: LinkSecurity, state: HudUiState): List<SecurityLine> = when (state) {
    is HudUiState.Connected -> listOfNotNull(
        security.rejection?.let { SecurityLine(it.whileShown()) },
        security.waitingLine(),
    )

    is HudUiState.WaitingForVehicle -> listOfNotNull(
        security.unreadableLine(),
        SecurityLine(R.string.hud_signing_clock_behind).takeIf { security.clockBehind },
        security.rejection?.let { SecurityLine(it.whileHidden()) },
        security.waitingLine(),
    )

    is HudUiState.LinkLost -> listOfNotNull(
        security.unreadableLine(R.string.hud_signing_lost_key_unreadable),
        SecurityLine(R.string.hud_signing_lost_clock_behind).takeIf { security.clockBehind },
        security.rejection?.let { SecurityLine(it.whileLost()) },
    ).take(1)

    else -> listOfNotNull(security.unreadableLine())
}

/** A recording keeps no signatures, so nothing of the live link's is said over one (ADR 0006, REQ-037). */
internal fun LinkSecurity.over(state: HudUiState, replaying: Boolean): LinkSecurity {
    val recorded = linkChipStateOf(state) == LinkChipState.REPLAY || (state as? HudUiState.LinkLost)?.recorded == true
    return if (replaying || recorded) LinkSecurity.UNKNOWN else this
}

private fun LinkSecurity.unreadableLine(@StringRes text: Int = R.string.hud_signing_key_unreadable_effect) =
    SecurityLine(text).takeIf { status == LinkSecurityStatus.KEY_UNREADABLE }

private fun LinkSecurity.waitingLine() =
    SecurityLine(R.string.hud_signing_key_waiting, AlertLevel.ADVISORY).takeIf { keyWaiting }

private fun FrameRejection.whileShown(): Int = when (this) {
    FrameRejection.BAD_SIGNATURE -> R.string.hud_signing_rejected_bad_signature
    FrameRejection.UNSIGNED -> R.string.hud_signing_rejected_unsigned
    FrameRejection.REPEATED -> R.string.hud_signing_rejected_repeated
    FrameRejection.TOO_MANY_STREAMS -> R.string.hud_signing_rejected_streams
}

private fun FrameRejection.whileHidden(): Int = when (this) {
    FrameRejection.BAD_SIGNATURE -> R.string.hud_signing_hidden_bad_signature
    FrameRejection.UNSIGNED -> R.string.hud_signing_hidden_unsigned
    FrameRejection.REPEATED -> R.string.hud_signing_hidden_repeated
    FrameRejection.TOO_MANY_STREAMS -> R.string.hud_signing_hidden_streams
}

private fun FrameRejection.whileLost(): Int = when (this) {
    FrameRejection.BAD_SIGNATURE -> R.string.hud_signing_lost_bad_signature
    FrameRejection.UNSIGNED -> R.string.hud_signing_lost_unsigned
    FrameRejection.REPEATED -> R.string.hud_signing_lost_repeated
    FrameRejection.TOO_MANY_STREAMS -> R.string.hud_signing_lost_streams
}
