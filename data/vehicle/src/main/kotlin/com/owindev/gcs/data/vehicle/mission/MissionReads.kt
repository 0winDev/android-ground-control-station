package com.owindev.gcs.data.vehicle.mission

import kotlin.time.Duration
import kotlinx.coroutines.flow.StateFlow

/** What an upload tells the mission read-back, so that a read and an upload never interleave (ADR 0010). */
internal interface MissionReads {

    /**
     * An upload was admitted: the mission is unknown and no read request leaves. Returns how long the upload waits
     * before it listens and sends, so that no answer to a read's request can still come: zero after none.
     */
    fun uploadStarted(): Duration

    /** The upload ended, whatever its result: the mission is read again. */
    fun uploadEnded()

    /** A download has started asking and not returned. */
    val downloading: StateFlow<Boolean>
}
