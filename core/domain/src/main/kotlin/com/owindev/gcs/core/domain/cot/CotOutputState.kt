package com.owindev.gcs.core.domain.cot

import kotlinx.coroutines.flow.StateFlow

/** What the Cursor on Target output does now (REQ-070). None of these says that anybody received an event. */
sealed interface CotOutputState {

    data object Off : CotOutputState

    /** On, but the active vehicle has no position that may be sent. */
    data object WaitingForPosition : CotOutputState

    data object Sending : CotOutputState

    /** The last event did not leave the device; the next one is still tried a second later. */
    data object NotSent : CotOutputState

    /** The output ended for [reason]: nothing is sent until the settings change or the app restarts. */
    data class Stopped(val reason: CotStopReason) : CotOutputState
}

enum class CotStopReason {
    /** The vehicle is heard from the destination's own address and port ([CotDestination.isOn]). */
    VEHICLE_ADDRESS,
    UNEXPECTED_ERROR,
}

/** Follows the output, which runs whoever observes it. Implemented in `:data:cot` and bound there with Hilt. */
interface CotOutputRepository {

    val state: StateFlow<CotOutputState>
}
