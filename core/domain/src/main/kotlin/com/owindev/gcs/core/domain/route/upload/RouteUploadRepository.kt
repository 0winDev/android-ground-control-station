package com.owindev.gcs.core.domain.route.upload

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.vehicle.command.CommandKey

/** Uploads a route to the active vehicle (REQ-057), one upload at a time and none while a command is waiting. */
interface RouteUploadRepository {

    /**
     * Uploads [route], once judged valid against the vehicle's home now, to the vehicle [key] was confirmed for, while
     * [key] is current. Returns its one result (REQ-056); cancelling the caller never stops it, [stop] does.
     */
    suspend fun upload(key: CommandKey, route: Route): UploadResult

    /** Stops the running upload, if any, as the operator's; a clear of a partial mission it already needs goes on. */
    fun stop()
}
