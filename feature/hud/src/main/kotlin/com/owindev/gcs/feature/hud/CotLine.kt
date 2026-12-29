package com.owindev.gcs.feature.hud

import androidx.annotation.StringRes
import com.owindev.gcs.core.domain.alert.AlertLevel
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotStopReason

/**
 * What the HUD says of the Cursor on Target output (REQ-071): plain without a [level], and nothing while it is off. One
 * short line, as it shares the telemetry's panel; the settings say what to do.
 */
internal data class CotLine(@param:StringRes val text: Int, val level: AlertLevel? = null)

internal fun cotLineOf(output: CotOutputState): CotLine? = when (output) {
    CotOutputState.Off -> null

    CotOutputState.Sending -> CotLine(R.string.hud_cot_sending)

    CotOutputState.WaitingForPosition -> CotLine(R.string.hud_cot_waiting)

    CotOutputState.NotSent -> CotLine(R.string.hud_cot_not_sent, AlertLevel.CAUTION)

    is CotOutputState.Stopped -> when (output.reason) {
        CotStopReason.VEHICLE_ADDRESS -> CotLine(R.string.hud_cot_stopped_vehicle_address, AlertLevel.CAUTION)
        CotStopReason.UNEXPECTED_ERROR -> CotLine(R.string.hud_cot_stopped_error, AlertLevel.CAUTION)
    }
}
