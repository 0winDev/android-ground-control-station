package com.owindev.gcs.data.vehicle.signing

import android.util.Log
import com.owindev.gcs.core.domain.time.DeviceClock
import java.util.concurrent.atomic.AtomicLongArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Counts the live link's frames by [FrameVerdict] and system ID since the app started (REQ-066), in a fixed space
 * whatever IDs are made up. What was not verified is logged with its count, at most once per [LOG_PERIOD] and verdict,
 * never the frame. [count] is called from the receive loop only.
 */
@Singleton
internal class FrameTally @Inject constructor(private val clock: DeviceClock) {

    private val counts = AtomicLongArray(FrameVerdict.entries.size * SYSTEM_IDS)
    private val totals = LongArray(FrameVerdict.entries.size)
    private val loggedAt = arrayOfNulls<ComparableTimeMark>(FrameVerdict.entries.size)

    /** [systemId] is what the frame says, true or not, or [UNKNOWN_SYSTEM]. */
    fun count(verdict: FrameVerdict, systemId: Int) {
        counts.incrementAndGet(indexOf(verdict, systemId))
        val total = ++totals[verdict.ordinal]
        if (verdict == FrameVerdict.VERIFIED || verdict == FrameVerdict.NO_KEY_NEEDED) return
        val last = loggedAt[verdict.ordinal]
        if (last != null && last.elapsedNow() < LOG_PERIOD) return
        loggedAt[verdict.ordinal] = clock.markNow()
        val outcome = if (verdict.accepted) "accepted" else "rejected"
        Log.w(TAG, "Frames $outcome, $verdict: $total so far, the last one from system $systemId")
    }

    fun of(verdict: FrameVerdict, systemId: Int): Long = counts.get(indexOf(verdict, systemId))

    private fun indexOf(verdict: FrameVerdict, systemId: Int) = verdict.ordinal * SYSTEM_IDS + systemId

    companion object {
        /** A frame of a message the codec does not know: its checksum is never checked, so neither is its header. */
        const val UNKNOWN_SYSTEM = 0

        val LOG_PERIOD: Duration = 5.seconds

        /** One byte on the wire. */
        private const val SYSTEM_IDS = 256
        private const val TAG = "LinkGate"
    }
}
