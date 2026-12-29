package com.owindev.gcs.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.cot.CotCallsign
import com.owindev.gcs.core.domain.cot.CotDestination
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotOutputState
import com.owindev.gcs.core.domain.cot.CotSettings
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import com.owindev.gcs.core.domain.vehicle.command.CommandRouteRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Sets up the Cursor on Target output (REQ-071). Turning it on is the only way to keep what was typed: all of it is
 * judged and saved then, and the fields are locked until it is turned off, which is also how a stopped output is tried
 * again.
 */
@HiltViewModel
class CotSettingsViewModel @Inject constructor(
    private val repository: CotSettingsRepository,
    private val routes: CommandRouteRepository,
    output: CotOutputRepository,
) : ViewModel() {

    /** Compose's own state: a flow would hand each key back to the field a frame late. */
    var typed: CotTyped by mutableStateOf(typedOf(repository.settings.value))
        private set

    private val local = MutableStateFlow(Local())

    val state: StateFlow<CotSettingsUiState> = combine(repository.settings, output.state, local, ::uiState)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(stopTimeout = 5.seconds),
            initialValue = uiState(repository.settings.value, output.state.value, local.value),
        )

    fun onTyping(field: CotField, text: String) {
        if (repository.settings.value.activeDestination != null) return
        typed = CotTyped(typed.texts + (field to text))
        local.update { it.copy(refused = it.refused - field.answers) }
    }

    fun onTurnOn() {
        val texts = typed.texts.mapValues { (_, text) -> text.trim() }
        val address = texts.getValue(CotField.ADDRESS)
        val port = texts.getValue(CotField.PORT).toIntOrNull()?.takeIf { it in CotDestination.PORTS }
        val destination = port?.let { CotDestination.of(address, it) }
        val callsign = CotCallsign.of(texts.getValue(CotField.CALLSIGN))
        val onVehicle = destination != null && routes.route.value?.let(destination::isOn) == true
        val refused = setOfNotNull(
            CotRefusal.ADDRESS.takeIf { CotDestination.of(address, CotDestination.DEFAULT_PORT) == null },
            CotRefusal.PORT.takeIf { port == null },
            CotRefusal.VEHICLE_ADDRESS.takeIf { onVehicle },
            CotRefusal.CALLSIGN.takeIf { callsign == null },
        )
        local.update { it.copy(refused = refused) }
        if (refused.isEmpty() && callsign != null) {
            val chosen = CotSettings(enabled = true, destination, callsign)
            typed = typedOf(chosen)
            save(chosen)
        }
    }

    /** What is stored stays, so it is there to turn on again. */
    fun onTurnOff() {
        save(repository.settings.value.copy(enabled = false))
    }

    private fun save(settings: CotSettings) {
        viewModelScope.launch {
            val kept = repository.save(settings)
            local.update { it.copy(notKept = !kept) }
        }
    }

    private data class Local(val refused: Set<CotRefusal> = emptySet(), val notKept: Boolean = false)

    private companion object {
        /** Enabled without a valid destination, the output is off (`CotSettings.activeDestination`). */
        fun uiState(settings: CotSettings, output: CotOutputState, local: Local) = CotSettingsUiState(
            on = settings.activeDestination != null,
            output = output,
            refused = local.refused,
            notKept = local.notKept,
        )
    }
}
