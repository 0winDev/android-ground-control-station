package com.owindev.gcs.feature.hud

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadProgress
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.leavesUnknownMission
import com.owindev.gcs.core.domain.route.upload.unresolved
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** The upload on the flight screen (REQ-057), from the upload alone, whatever the link, the vehicle or the editor do. */
@HiltViewModel
class HudUploadViewModel @Inject constructor(uploads: RouteUploadRepository) : ViewModel() {

    val state: StateFlow<UploadNotice> = uploads.state
        .map { it.toNotice() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(stopTimeout = STOP_TIMEOUT),
            initialValue = uploads.state.value.toNotice(),
        )

    private companion object {
        /** Survives a configuration change. */
        val STOP_TIMEOUT: Duration = 5.seconds
    }
}

/**
 * The [running] upload, `null` with none; the system the last one did not complete on, [notCompletedOn], when it left
 * no doubt of its mission; and those [incompleteOn] which an upload may have left an incomplete one.
 */
data class UploadNotice(
    val running: RunningUpload? = null,
    val notCompletedOn: Int? = null,
    val incompleteOn: List<Int> = emptyList(),
)

data class RunningUpload(val systemId: Int, val progress: UploadProgress)

/** Only an accepted upload ends in silence, so a line that goes away never hides a failure. */
internal fun UploadState?.toNotice() = UploadNotice(
    running = (this as? UploadState.Running)?.let { RunningUpload(it.key.systemId.value, it.progress) },
    notCompletedOn = (this as? UploadState.Ended)
        ?.takeIf { it.result != UploadResult.Accepted && !it.result.leavesUnknownMission }
        ?.key?.systemId?.value,
    incompleteOn = this?.unresolved.orEmpty().map { it.key.systemId.value }.distinct().sorted(),
)
