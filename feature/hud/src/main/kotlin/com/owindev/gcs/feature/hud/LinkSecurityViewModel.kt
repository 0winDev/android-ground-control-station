package com.owindev.gcs.feature.hud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.signing.LinkSecurityRepository
import com.owindev.gcs.core.domain.signing.LinkSecurityStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.stateIn

/** Whether the link is signed, for the HUD (REQ-068); never a remembered "signed" when the screen comes back. */
@HiltViewModel
class LinkSecurityViewModel @Inject constructor(repository: LinkSecurityRepository) : ViewModel() {

    val status: StateFlow<LinkSecurityStatus> = repository.status.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(stopTimeout = 5.seconds, replayExpiration = Duration.ZERO),
        initialValue = LinkSecurityStatus.UNKNOWN,
    )
}
