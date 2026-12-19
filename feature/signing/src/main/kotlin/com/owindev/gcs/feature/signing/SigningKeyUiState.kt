package com.owindev.gcs.feature.signing

import com.owindev.gcs.core.domain.signing.KeyChangeVerdict
import com.owindev.gcs.core.domain.signing.SigningKeyState

/** Where the key stands and whether it may be made now; never the key's text, which is [KeyText] (REQ-065). */
data class SigningKeyUiState(
    val key: SigningKeyState = SigningKeyState.LOADING,
    val verdict: KeyChangeVerdict = KeyChangeVerdict.CANNOT_TELL,
    val making: Boolean = false,
    val makeFailed: Boolean = false,
    val readingSlowly: Boolean = false,
) {

    /** What drops a slide that started on it (REQ-050): the key's state, or whether a vehicle is armed. */
    val confirmKey: KeyChangeKey get() = KeyChangeKey(key, verdict)

    /** Making a key here never replaces an active one: that is a change. */
    val offersMake: Boolean get() = key in MAKEABLE
}

data class KeyChangeKey(val key: SigningKeyState, val verdict: KeyChangeVerdict) {

    val allowsMake: Boolean get() = key in MAKEABLE && verdict != KeyChangeVerdict.VEHICLE_ARMED
}

/**
 * The text of the key just made, its only copy (REQ-065): kept by the ViewModel alone, never in a UI state, a saved
 * state or a log.
 */
class KeyText(val text: String) {

    val groups: List<String> get() = text.split(SEPARATOR)

    override fun toString(): String = "KeyText(hidden)"

    private companion object {
        const val SEPARATOR = '-'
    }
}

private val MAKEABLE = setOf(
    SigningKeyState.NONE,
    SigningKeyState.WAITING,
    SigningKeyState.UNREADABLE,
    SigningKeyState.UNREADABLE_NEW_WAITING,
)
