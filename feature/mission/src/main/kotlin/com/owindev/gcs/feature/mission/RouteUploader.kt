package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.readback.MissionComparator
import com.owindev.gcs.core.domain.route.readback.MissionRead
import com.owindev.gcs.core.domain.route.readback.MissionReadRepository
import com.owindev.gcs.core.domain.route.upload.RouteUploadRepository
import com.owindev.gcs.core.domain.route.upload.UploadResult
import com.owindev.gcs.core.domain.route.upload.UploadState
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.domain.vehicle.command.CommandRepository
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What an upload from the editor needs of the vehicle. */
class UploadSources @Inject constructor(
    internal val uploads: RouteUploadRepository,
    internal val commands: CommandRepository,
    internal val reads: MissionReadRepository,
    internal val comparator: MissionComparator,
)

/**
 * Uploads the [draft]'s route (REQ-057): a tap opens the confirmation, a slide uploads, and the sheet then follows the
 * upload to its result. The upload goes on without the editor, and so does its result. [unapplied] says something
 * typed waits: nothing is uploaded meanwhile.
 */
internal class RouteUploader(
    private val draft: RouteDraft,
    private val sources: UploadSources,
    private val scope: CoroutineScope,
    private val cover: EditorCover,
    private val unapplied: () -> Boolean,
    private val onUnnamed: () -> Unit,
) {

    private val request = MutableStateFlow<Request?>(null)
    private val refused = MutableStateFlow<RefusedUpload?>(null)

    /** The button that stops and the one that forgets a result take the same place on the sheet. */
    private val stopHold = TouchHold(scope)
    private val dismissHold = TouchHold(scope)

    /** Nothing announces that a gate closed or opened, so each is asked again. */
    private val rechecks: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(RECHECK)
        }
    }

    private val asked: Flow<Pair<Request?, RefusedUpload?>> =
        combine(request, refused, rechecks) { request, refused, _ -> request to refused }

    val state: StateFlow<UploadUiState> = combine(
        draft.states,
        sources.commands.commandKey,
        sources.uploads.state,
        sources.reads.read,
        asked,
    ) { editor, key, upload, read, (asked, refused) ->
        val status = statusOf(upload, refused, read, key, editor)
        dismissHold.onShown(status != null && status.upload !is UploadState.Running)
        val sheet = when (asked) {
            null -> null
            is Request.Offer -> offerOf(asked, key, editor)
            Request.Status -> UploadSheet.Status.takeIf { status != null }
        }
        // A sheet that could not be shown once is over: it never comes back by itself.
        if (asked != null && sheet == null && request.compareAndSet(asked, null)) cover.uncover()
        UploadUiState(sheet, status)
    }
        // Nobody looks for a while: what was open was not confirmed, and never reopens by itself.
        .onCompletion { onClose() }
        .stateIn(scope, SharingStarted.WhileSubscribed(stopTimeout = STOP_TIMEOUT), UploadUiState())

    /** Opens the confirmation, or the running upload; a route without a name is asked for it first. */
    fun onShow() {
        when {
            sources.uploads.state.value is UploadState.Running -> onShowStatus()
            unapplied() -> Unit
            draft.state.value.name == null -> onUnnamed()
            else -> open(Request.Offer(openedOn = sources.commands.commandKey.value))
        }
    }

    fun onShowStatus() = open(Request.Status)

    fun onClose() {
        if (request.value == null) return
        request.value = null
        cover.uncover()
    }

    /**
     * Uploads the route the slide confirmed, only if it is the editor's own now, with nothing typed and not applied:
     * the state drawn can lag behind both. The repository judges it again.
     */
    fun onConfirm(confirmed: UploadKey) {
        val editor = draft.state.value
        val current = confirmed.command == sources.commands.commandKey.value &&
            confirmed.route == editor.route &&
            confirmed.name == editor.name
        if (request.value !is Request.Offer || unapplied() || !current) return
        refused.value = null
        // Undispatched: the upload is already admitted or refused when its sheet opens, which would close on neither.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = sources.uploads.upload(confirmed.command, confirmed.route)
            if (result is UploadResult.NotSent && !isKept(confirmed, result)) {
                refused.value = RefusedUpload(confirmed, result.reason)
            }
        }
        dismissHold.start()
        request.value = Request.Status
    }

    /** Ignored just after a tap opened the sheet: its second tap is not meant for the upload. */
    fun onStop() {
        if (!stopHold.holds) sources.uploads.stop()
    }

    /**
     * Forgets what [shown] said, once read, unless it warns of an unknown mission; a newer result stays, and so does
     * one that just took the stop's place.
     */
    fun onDismiss(shown: UploadStatus) {
        if (dismissHold.holds || shown.warns) return
        refused.compareAndSet(shown.refused, null)
        (shown.upload as? UploadState.Ended)?.let(sources.uploads::dismiss)
        onClose()
    }

    private fun open(sheet: Request) {
        if (request.value == null && !cover.cover()) return
        stopHold.start()
        dismissHold.start()
        request.value = sheet
    }

    /** One refused before it was admitted is not in the repository's state. */
    private fun isKept(confirmed: UploadKey, result: UploadResult): Boolean {
        val last = sources.uploads.state.value as? UploadState.Ended
        return last?.key == confirmed.command && last.route == confirmed.route && last.result == result
    }

    /** Only on the connection it was opened on: never for a vehicle the operator was not looking at. */
    private fun offerOf(request: Request.Offer, key: CommandKey?, editor: MissionUiState): UploadSheet.Offer? {
        val name = editor.name
        if (key != request.openedOn || name == null) return null
        return UploadSheet.Offer(
            route = editor.route,
            name = name,
            unsaved = editor.unsaved,
            key = key?.let { UploadKey(it, editor.route, name) },
            refusal = key?.let { sources.uploads.refusalNow(it, editor.route) },
        )
    }

    private fun statusOf(
        upload: UploadState?,
        refused: RefusedUpload?,
        read: MissionRead,
        key: CommandKey?,
        editor: MissionUiState,
    ): UploadStatus? {
        if (upload == null && refused == null) return null
        val ended = upload as? UploadState.Ended
        // Another vehicle's mission says nothing of the one this upload left.
        val sameVehicle = ended?.takeIf { it.key.systemId == key?.systemId }
        return UploadStatus(
            upload = upload,
            refused = refused,
            readBack = sameVehicle?.let { sources.comparator.words(it.route, read, key) },
            readAge = (read as? MissionRead.Read)
                ?.takeIf { sameVehicle != null && it.key == key }
                ?.let { it.startedAt.elapsedNow().inWholeSeconds.seconds },
            otherRoute = upload != null && upload.route != editor.route && ended?.result !is UploadResult.NotSent,
            otherConnection = ended != null && ended.key != key,
        )
    }

    private sealed interface Request {

        data class Offer(val openedOn: CommandKey?) : Request

        data object Status : Request
    }

    private companion object {
        val RECHECK: Duration = 500.milliseconds

        /** Survives a configuration change. */
        val STOP_TIMEOUT: Duration = 5.seconds
    }
}
