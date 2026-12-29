package com.owindev.gcs.feature.settings

import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings

/** Why a field was refused when the output was turned on. */
enum class CotRefusal { ADDRESS, VEHICLE_ADDRESS, PORT, CALLSIGN }

/** A field to type in, with the refusals it [shows] and those that typing in it [answers]. */
enum class CotField(internal val shows: Set<CotRefusal>, internal val answers: Set<CotRefusal> = shows) {
    ADDRESS(shows = setOf(CotRefusal.ADDRESS, CotRefusal.VEHICLE_ADDRESS)),
    PORT(shows = setOf(CotRefusal.PORT), answers = setOf(CotRefusal.PORT, CotRefusal.VEHICLE_ADDRESS)),
    CALLSIGN(shows = setOf(CotRefusal.CALLSIGN)),
}

/** What the fields hold as typed; never printed, so no log can hold it. */
data class CotTyped(val texts: Map<CotField, String>) {

    override fun toString(): String = "CotTyped(hidden)"
}

/** [on] as the settings say it, which locks the fields, and what the [output] does; [notKept] past a restart. */
data class CotSettingsUiState(
    val on: Boolean,
    val output: CotOutputState,
    val refused: Set<CotRefusal> = emptySet(),
    val notKept: Boolean = false,
)

internal class CotActions(
    val onTyping: (CotField, text: String) -> Unit = { _, _ -> },
    val onTurnOn: () -> Unit = {},
    val onTurnOff: () -> Unit = {},
)

internal fun typedOf(settings: CotSettings) = CotTyped(
    mapOf(
        CotField.ADDRESS to settings.destination?.address.orEmpty(),
        CotField.PORT to (settings.destination?.port ?: CotDestination.DEFAULT_PORT).toString(),
        CotField.CALLSIGN to settings.callsign.text,
    ),
)
