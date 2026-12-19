package com.owindev.gcs.feature.signing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
 * Makes the link's key behind a slide (REQ-067) and holds its text until the operator has entered it (REQ-065). The
 * text lives in this ViewModel only, so it outlives a rotation and is gone with the screen: a key made while the
 * screen closed is stored all the same, and the operator makes another.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SigningKeyViewModel @Inject constructor(
    private val repository: SigningKeyRepository,
    private val vehicleRepository: VehicleRepository,
    private val rule: KeyChangeRule,
) : ViewModel() {

    private val local = MutableStateFlow(Making())
    private val madeText = MutableStateFlow<KeyText?>(null)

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

    val state: StateFlow<SigningKeyUiState> =
        combine(repository.state, vehicleRepository.vehicles, local, readingSlowly) { key, vehicles, making, slow ->
            SigningKeyUiState(
                key = key,
                verdict = rule.verdictOf(vehicles.values),
                making = making.running,
                makeFailed = making.failed,
                readingSlowly = slow,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), SigningKeyUiState())

    /** The text of the key just made, `null` once the operator is done with it. */
    val keyText: StateFlow<KeyText?> = madeText.asStateFlow()

    /** Judged again from the sources, not the published state: a slide drawn a frame earlier may be out of date. */
    fun onMake(confirmed: KeyChangeKey) {
        val now = KeyChangeKey(repository.state.value, rule.verdictOf(vehicleRepository.vehicles.value.values))
        if (confirmed != now || !now.allowsMake || local.value.running) return
        local.value = Making(running = true)
        madeText.value = null
        viewModelScope.launch {
            val made = repository.make()
            madeText.value = (made as? MakeKeyResult.Made)?.let { KeyText(it.text) }
            local.value = Making(failed = made is MakeKeyResult.StorageFailed)
        }
    }

    fun onTextDone() {
        madeText.value = null
    }

    private data class Making(val running: Boolean = false, val failed: Boolean = false)

    private companion object {
        val STOP_TIMEOUT = 5.seconds
        val SLOW_READ = 3.seconds
    }
}
