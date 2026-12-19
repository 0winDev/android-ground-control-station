package com.owindev.gcs.feature.signing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.KeyChangeRule
import com.owindev.gcs.core.domain.signing.MakeKeyResult
import com.owindev.gcs.core.domain.signing.SigningKeyRepository
import com.owindev.gcs.core.domain.signing.SigningKeyState
import com.owindev.gcs.core.domain.vehicle.VehicleRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/**
 * Makes, changes and removes the link's key behind slides (REQ-067) and holds the text of one just made until the
 * operator has entered it (REQ-065). The text lives in this ViewModel only, so it outlives a rotation and is gone with
 * the screen: a key made while the screen closed is stored all the same, and the operator makes another.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SigningKeyViewModel @Inject constructor(
    private val repository: SigningKeyRepository,
    private val vehicleRepository: VehicleRepository,
    private val rule: KeyChangeRule,
    private val clipboard: KeyClipboard,
) : ViewModel() {

    private val local = MutableStateFlow(Changing())
    private val madeText = MutableStateFlow<KeyText?>(null)
    private val copied = MutableStateFlow<Copied?>(null)

    /** Keystore can hang: past [SLOW_READ] the operator is told, and may restart the app. */
    private val readingSlowly: Flow<Boolean> = repository.state
        .map { it == SigningKeyState.LOADING }
        .distinctUntilChanged()
        .transformLatest { loading ->
            emit(false)
            if (loading) {
                delay(SLOW_READ)
                emit(true)
            }
        }

    val state: StateFlow<SigningKeyUiState> = combine(
        repository.state,
        vehicleRepository.vehicles,
        local,
        readingSlowly,
        copied,
    ) { key, vehicles, changing, slow, copy ->
        SigningKeyUiState(
            key = key,
            verdict = rule.verdictOf(vehicles.values),
            changing = changing.running,
            failed = changing.failed,
            readingSlowly = slow,
            copy = when {
                copy == null -> KeyCopy.NONE
                copy.at == null -> KeyCopy.KEPT
                else -> KeyCopy.EMPTIED_LATER
            },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), SigningKeyUiState())

    /** The text of the key just made, `null` once the operator is done with it. */
    val keyText: StateFlow<KeyText?> = madeText.asStateFlow()

    /** Judged again from the sources, not the published state: a slide drawn a frame earlier may be out of date. */
    fun onChange(action: KeyAction, confirmed: KeyChangeKey) {
        val now = KeyChangeKey(repository.state.value, rule.verdictOf(vehicleRepository.vehicles.value.values))
        if (confirmed != now || !now.allows(action) || local.value.running != null) return
        local.value = Changing(running = action)
        if (action == KeyAction.MAKE) dropText()
        viewModelScope.launch {
            val done = when (action) {
                KeyAction.MAKE -> make()
                KeyAction.CANCEL_NEW -> repository.cancelNew() == KeyChangeResult.DONE
                KeyAction.REMOVE -> repository.remove() == KeyChangeResult.DONE
            }
            if (done && action != KeyAction.MAKE) dropText()
            local.value = Changing(failed = action.takeUnless { done })
        }
    }

    fun onCopy() {
        madeText.value?.let { copied.value = Copied(clipboard.copy(it.text)) }
    }

    fun onTextDone() {
        dropText()
    }

    override fun onCleared() {
        dropText()
    }

    private suspend fun make(): Boolean {
        val made = repository.make() as? MakeKeyResult.Made ?: return false
        madeText.value = KeyText(made.text)
        return true
    }

    private fun dropText() {
        madeText.value = null
        copied.value?.at?.let(clipboard::emptyIfStill)
        copied.value = null
    }

    /** [at] is `null` when the clipboard did not say when the copy reached it: then it cannot be emptied. */
    private data class Copied(val at: Long?)

    private data class Changing(val running: KeyAction? = null, val failed: KeyAction? = null)

    private companion object {
        val STOP_TIMEOUT = 5.seconds
        val SLOW_READ = 3.seconds
    }
}
