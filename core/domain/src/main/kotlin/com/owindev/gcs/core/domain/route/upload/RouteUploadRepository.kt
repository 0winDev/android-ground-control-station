package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import kotlinx.coroutines.flow.StateFlow

/** Uploads a route to the active vehicle (REQ-057), one upload at a time and none while a command is waiting. */
interface RouteUploadRepository {

    /**
     * The running upload, or the last one and its result, whatever happens to the link or to whoever asked for it.
     * `null` before any, once dismissed, or if the last one broke without a result, so it never proves that the
     * vehicle's mission is untouched. An upload refused before it is admitted changes nothing here.
     */
    val state: StateFlow<UploadState?>

    /**
     * Why [route] could not be uploaded on [key] now, by the same checks [upload] and its first message pass; `null`
     * if it could. It decides what to offer, never what to send: [upload] checks everything again.
     */
    fun refusalNow(key: CommandKey, route: Route): UploadNotSentReason?

    /**
     * Uploads [route], once judged valid against the vehicle's home now, to the vehicle [key] was confirmed for, while
     * [key] is current. Returns its one result (REQ-056); cancelling the caller never stops it, [stop] does.
     */
    suspend fun upload(key: CommandKey, route: Route): UploadResult

    /** Stops the running upload, if any, as the operator's; a clear of a partial mission it already needs goes on. */
    fun stop()

    /**
     * Forgets [ended], once the operator has read it, if it is still the last upload's result and nothing of it is
     * [unresolved]: only a later upload that changes that vehicle's mission ends the warning.
     */
    fun dismiss(ended: UploadState.Ended)
}
