package com.owindev.gcs.feature.signing

import com.owindev.gcs.core.domain.signing.KeyChangeVerdict
import com.owindev.gcs.core.domain.signing.SigningKeyState

/** Where the key stands and what may change it now; never the key's text, which is [KeyText] (REQ-065). */
data class SigningKeyUiState(
    val key: SigningKeyState = SigningKeyState.LOADING,
    val verdict: KeyChangeVerdict = KeyChangeVerdict.CANNOT_TELL,
    val changing: KeyAction? = null,
    val failed: KeyAction? = null,
    val readingSlowly: Boolean = false,
    val copy: KeyCopy = KeyCopy.NONE,
) {

    /** What drops a slide that started on it (REQ-050): the key's state, or why a change may not start. */
    val confirmKey: KeyChangeKey get() = KeyChangeKey(key, verdict)

    fun offers(action: KeyAction): Boolean = action.isOfferedOn(key)
}

/** Whether the text was copied, and whether the app can tell its copy apart to empty it. */
enum class KeyCopy { NONE, EMPTIED_LATER, KEPT }

/** Each change has its own slide (REQ-067). A key made over an active one only waits: that is a change. */
enum class KeyAction(private val offeredOn: Set<SigningKeyState>) {
    MAKE(SigningKeyState.entries.toSet() - SigningKeyState.LOADING),
    CANCEL_NEW(NEW_WAITING),
    REMOVE(
        setOf(
            SigningKeyState.ACTIVE,
            SigningKeyState.ACTIVE_NEW_WAITING,
            SigningKeyState.UNREADABLE,
            SigningKeyState.UNREADABLE_NEW_WAITING,
        ),
    ),
    ;

    fun isOfferedOn(key: SigningKeyState): Boolean = key in offeredOn
}

data class KeyChangeKey(val key: SigningKeyState, val verdict: KeyChangeVerdict) {

    fun allows(action: KeyAction): Boolean = action.isOfferedOn(key) && verdict !in REFUSING

    private companion object {
        val REFUSING = setOf(
            KeyChangeVerdict.VEHICLE_ARMED,
            KeyChangeVerdict.TRANSFER_RUNNING,
            KeyChangeVerdict.COMMAND_RUNNING,
        )
    }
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

/** The states with a new key that waits for the vehicle. */
internal val SigningKeyState.hasNew: Boolean get() = this in NEW_WAITING

private val NEW_WAITING = setOf(
    SigningKeyState.WAITING,
    SigningKeyState.ACTIVE_NEW_WAITING,
    SigningKeyState.UNREADABLE_NEW_WAITING,
)
