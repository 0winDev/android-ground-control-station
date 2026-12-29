package com.owindev.gcs.feature.hud

import androidx.lifecycle.ViewModel
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotOutputState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/** The Cursor on Target output for the HUD (REQ-071): it runs whoever looks, so its state is always the current one. */
@HiltViewModel
class HudCotViewModel @Inject constructor(repository: CotOutputRepository) : ViewModel() {

    val output: StateFlow<CotOutputState> = repository.state
}
