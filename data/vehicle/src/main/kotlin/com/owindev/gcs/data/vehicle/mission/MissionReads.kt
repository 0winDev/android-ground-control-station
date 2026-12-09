package com.owindev.gcs.data.vehicle.mission

/** What an upload tells the mission read-back, so that a read and an upload never interleave (ADR 0010). */
internal interface MissionReads {

    /** An upload was admitted: the mission is unknown and no read request leaves. `true` if a read was asking. */
    fun uploadStarted(): Boolean

    /** The upload ended, whatever its result: the mission is read again. */
    fun uploadEnded()
}
