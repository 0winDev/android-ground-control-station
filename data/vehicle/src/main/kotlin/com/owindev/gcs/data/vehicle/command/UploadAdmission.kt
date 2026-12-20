package com.owindev.gcs.data.vehicle.command

import com.owindev.gcs.core.domain.vehicle.command.NotSentReason

/** One exchange at a time between commands and route uploads (ADR 0010), decided under the command service's lock. */
internal interface UploadAdmission {

    /** Why [admitUpload] would refuse an upload now, `null` if it would admit one. */
    fun refusalToUpload(): NotSentReason?

    /**
     * A token for a new upload, or `null` while a command waits or listens for a late answer, another upload runs, a
     * clear's answer may still come or a key action runs.
     */
    fun admitUpload(): Any?

    /**
     * The upload of [token] ended. After a clear without answer, no upload starts for [CommandExchange.LATE_WINDOW]:
     * the clear's late MISSION_ACK names no request and would answer the next one.
     */
    fun uploadEnded(token: Any, clearUnanswered: Boolean)
}
