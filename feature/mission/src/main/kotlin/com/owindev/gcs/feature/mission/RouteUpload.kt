package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.upload.UploadNotSentReason
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.route.upload.unresolved
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import kotlin.time.Duration

/** The upload's [sheet], `null` while closed, and [status], `null` while there is nothing to say (REQ-057). */
internal data class UploadUiState(val sheet: UploadSheet? = null, val status: UploadStatus? = null)

internal sealed interface UploadSheet {

    /**
     * The confirmation of the upload of [route] as [name]. [key] is what the slide confirms, `null` with no live
     * vehicle; [refusal] is why it could not leave now. [unsaved] says it would be lost with the process.
     */
    data class Offer(
        val route: Route,
        val name: RouteName,
        val unsaved: Boolean,
        val key: UploadKey?,
        val refusal: UploadNotSentReason?,
    ) : UploadSheet

    data object Status : UploadSheet
}

/** What a slide confirms: any change drops it, and what is uploaded is what it confirmed (REQ-050). */
internal data class UploadKey(val command: CommandKey, val route: Route, val name: RouteName)

/**
 * The running upload or the last one's result, [upload], and the one asked for after it that never left, [refused],
 * shown apart: it hides nothing. [readBack] is what the vehicle held against the uploaded route when last read,
 * [readAge] ago, `null` while running or not read; [otherRoute] says the editor holds another route than the uploaded
 * one; [otherConnection] that the vehicle's connection is no longer the upload's.
 */
internal data class UploadStatus(
    val upload: UploadState?,
    val refused: RefusedUpload? = null,
    val readBack: Words? = null,
    val readAge: Duration? = null,
    val otherRoute: Boolean = false,
    val otherConnection: Boolean = false,
)

/** Whether this upload, or one before it that it did not resolve, may have left an unknown mission. */
internal val UploadStatus.warns: Boolean
    get() = unresolved.isNotEmpty()

internal val UploadStatus.unresolved: List<UploadState.Ended>
    get() = (upload as? UploadState.Ended)?.unresolved.orEmpty()

internal data class RefusedUpload(val key: UploadKey, val reason: UploadNotSentReason)

internal class UploadActions(
    val onShow: () -> Unit = {},
    val onShowStatus: () -> Unit = {},
    val onConfirm: (UploadKey) -> Unit = {},
    val onStop: () -> Unit = {},
    val onDismiss: (UploadStatus) -> Unit = {},
    val onClose: () -> Unit = {},
)
