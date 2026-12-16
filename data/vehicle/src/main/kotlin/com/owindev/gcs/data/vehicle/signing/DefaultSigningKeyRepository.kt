package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.signing.SigningKeyState
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.SecureRandom
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Keeps the link's keys in [file] and in memory, for the link to sign and verify with (REQ-065). They are read in
 * [scope] when this is created. Logs carry the kind of a failure, never its message.
 */
internal class DefaultSigningKeyRepository(
    private val file: SigningKeyFile,
    private val random: SecureRandom,
    private val ioDispatcher: CoroutineDispatcher,
    scope: CoroutineScope,
) : SigningKeyRepository {

    private val lock = Mutex()
    private val currentKeys = MutableStateFlow(LinkKeys(ActiveKey.Loading))
    private val currentState = MutableStateFlow(SigningKeyState.LOADING)

    /** The keys whose activation did not reach the disk, pending while they are the ones in use. Under [lock]. */
    private var unstored: LinkKeys? = null

    /** The keys themselves: for the link only, never for a screen. */
    val keys: StateFlow<LinkKeys> = currentKeys.asStateFlow()

    override val state: StateFlow<SigningKeyState> = currentState.asStateFlow()

    init {
        scope.launch { withKeys { } }
    }

    override suspend fun make(): MakeKeyResult = withKeys { known ->
        // Read once more: a key that only failed for a moment is not given up.
        val current = if (known.state == SigningKeyState.UNREADABLE) load() else known
        val text = SigningKeyText.random(random)
        val made = LinkKeys(current.active, waiting = SigningKeyText.keyOf(text))
        val stored = attempt("A new signing key was not stored") {
            // What cannot be opened may have a broken sealing key.
            if (current.state == SigningKeyState.UNREADABLE) file.renewSealingKey()
            file.write(made)
        }
        if (stored == null) {
            // Or the sealing key just made would read as a lost file.
            if (current.state == SigningKeyState.NONE) attemptOften("A sealing key was left behind") { file.delete() }
            publish(current)
            MakeKeyResult.StorageFailed
        } else {
            publish(made)
            MakeKeyResult.Made(text)
        }
    }

    override suspend fun cancelNew(): KeyChangeResult = withKeys { current ->
        val kept = LinkKeys(current.active)
        when {
            current.waiting == null -> KeyChangeResult.DONE

            kept.state == SigningKeyState.NONE -> clear()

            attempt("The waiting signing key was not forgotten") { file.write(kept) } == null ->
                KeyChangeResult.STORAGE_FAILED

            else -> KeyChangeResult.DONE.also { publish(kept) }
        }
    }

    override suspend fun remove(): KeyChangeResult = withKeys { clear() }

    /**
     * Makes the waiting key the active one once the vehicle has signed with [proved]; a key replaced or cancelled
     * meanwhile does nothing. It is active even if it cannot be stored, which is [KeyChangeResult.STORAGE_FAILED]: call
     * again to store it, or after a restart it would wait for the vehicle's next signature.
     */
    suspend fun activate(proved: ByteArray): KeyChangeResult = withKeys { current ->
        val isWaiting = current.waiting.contentEquals(proved)
        val keys = if (isWaiting) LinkKeys(ActiveKey.Held(proved.copyOf())).also(::publish) else current
        if (isWaiting || current === unstored) {
            val stored = attemptOften("The active signing key was not stored") { file.write(keys) }
            unstored = keys.takeIf { stored == null }
        }
        if (keys === unstored) KeyChangeResult.STORAGE_FAILED else KeyChangeResult.DONE
    }

    private suspend fun clear(): KeyChangeResult {
        attempt("A signing key was not removed") { file.delete() }
        publish(load())
        return if (currentState.value == SigningKeyState.NONE) KeyChangeResult.DONE else KeyChangeResult.STORAGE_FAILED
    }

    /**
     * One change at a time, off the main thread, and never before the stored keys are read. Not cancellable: what is on
     * the disk and what is published never part.
     */
    private suspend fun <T> withKeys(action: suspend (LinkKeys) -> T): T = withContext(ioDispatcher + NonCancellable) {
        lock.withLock {
            if (currentState.value == SigningKeyState.LOADING) publish(load())
            action(currentKeys.value)
        }
    }

    /** Keys that cannot be read are lost, even with no file: never "no key" (ADR 0012). The next start reads again. */
    private suspend fun load(): LinkKeys =
        attemptOften("The signing keys cannot be read") { file.read() } ?: LinkKeys(ActiveKey.Lost)

    // Keystore can fail for a moment.
    private suspend fun <T : Any> attemptOften(failure: String, action: () -> T): T? {
        repeat(ATTEMPTS - 1) {
            attempt(failure, action)?.let { return it }
            delay(RETRY_DELAY)
        }
        return attempt(failure, action)
    }

    private fun publish(keys: LinkKeys) {
        currentKeys.value = keys
        currentState.value = keys.state
    }

    /** What [action] gives, or `null` if the storage failed. */
    private fun <T : Any> attempt(failure: String, action: () -> T): T? {
        val error = try {
            return action()
        } catch (error: IOException) {
            error
        } catch (error: GeneralSecurityException) {
            error
        } catch (error: ProviderException) {
            error
        }
        Log.w(TAG, "$failure: ${error.javaClass.simpleName}")
        return null
    }

    private companion object {
        const val TAG = "SigningKeyRepository"
        const val ATTEMPTS = 3
        val RETRY_DELAY = 200.milliseconds
    }
}
