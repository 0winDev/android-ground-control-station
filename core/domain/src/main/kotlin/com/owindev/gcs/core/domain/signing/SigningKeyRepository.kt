package com.owindev.gcs.core.domain.signing

import kotlinx.coroutines.flow.StateFlow

/**
 * The link's one signing key, kept encrypted on the device (REQ-065). No storage failure reaches the caller as an
 * exception. Whether a key may be changed now (REQ-067: no live vehicle armed) is the caller's to check; a mission
 * transfer running refuses every change here too, as it is admitted under the same lock as an upload.
 */
interface SigningKeyRepository {

    val state: StateFlow<SigningKeyState>

    /**
     * Makes a new key that waits for the vehicle, in place of one already waiting. An active key stays in use. A caller
     * cancelled meanwhile loses the text, not the key: it can only make another.
     */
    suspend fun make(): MakeKeyResult

    /** Forgets the key that waits for the vehicle, if there is one. */
    suspend fun cancelNew(): KeyChangeResult

    /** Forgets every key, readable or not: the link goes back to unsigned. */
    suspend fun remove(): KeyChangeResult
}

/** How a [SigningKeyRepository.make] ended. */
sealed interface MakeKeyResult {

    /**
     * The [text] to enter in the vehicle, exactly as it is. This is its only copy: the repository does not keep it.
     */
    class Made(val text: String) : MakeKeyResult {

        override fun toString(): String = "Made(hidden)"
    }

    /** The key could not be stored: [SigningKeyRepository.state] says what is left. */
    data object StorageFailed : MakeKeyResult

    /** A mission transfer runs: nothing was made. */
    data object TransferRunning : MakeKeyResult
}

/** How a [SigningKeyRepository.cancelNew] or [SigningKeyRepository.remove] ended. */
enum class KeyChangeResult {

    DONE,

    /** The storage refused the change: [SigningKeyRepository.state] says what is left. */
    STORAGE_FAILED,

    /** A mission transfer runs: nothing changed. */
    TRANSFER_RUNNING,
}
