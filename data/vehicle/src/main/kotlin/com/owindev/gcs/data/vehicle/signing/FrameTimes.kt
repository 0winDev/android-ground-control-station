package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.FrameAges
import com.owindev.gcs.core.domain.signing.FrameRejection
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.SystemId
import java.util.concurrent.atomic.AtomicLongArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * When the last live frame of each kind came, by the system ID it says (REQ-068), in a fixed space whatever IDs are
 * made up. [arrived] and [clear] are called from the receive loop only; [of] from any thread.
 */
@Singleton
internal class FrameTimes @Inject constructor(clock: DeviceClock, private val rule: LinkSecurityRule) {

    private val start = clock.markNow()

    /** Nanoseconds since [start], or [NEVER]. */
    private val times = AtomicLongArray(Kind.entries.size * SYSTEM_IDS).also(::forget)

    /** [systemId] is what the frame says, true or not. Only an autopilot's frame is also [ANY_VEHICLE]'s. */
    fun arrived(verdict: FrameVerdict, systemId: Int, fromAutopilot: Boolean) {
        if (systemId != ANY_VEHICLE) record(verdict, systemId, fromAutopilot)
        if (fromAutopilot) record(verdict, ANY_VEHICLE, fromAutopilot = true)
    }

    /** What came under another key says nothing of the one now. */
    fun clear() = forget(times)

    /** The ages of the frames of [systemId], or of any autopilot's while there is no active vehicle. */
    fun of(systemId: SystemId?): FrameAges {
        val slot = systemId?.value ?: ANY_VEHICLE
        return FrameAges(
            verified = ageOf(Kind.VERIFIED, slot),
            signedWithoutKey = ageOf(Kind.SIGNED_WITHOUT_KEY, slot),
            clockBehind = ageOf(Kind.CLOCK_BEHIND, slot),
            rejected = REJECTIONS.mapNotNull { (reason, kind) -> ageOf(kind, slot)?.let { reason to it } }.toMap(),
        )
    }

    private fun record(verdict: FrameVerdict, slot: Int, fromAutopilot: Boolean) {
        when (verdict) {
            FrameVerdict.VERIFIED -> if (fromAutopilot) mark(Kind.VERIFIED, slot)

            FrameVerdict.NOT_VERIFIED -> if (fromAutopilot) mark(Kind.SIGNED_WITHOUT_KEY, slot)

            FrameVerdict.UNSIGNED -> mark(Kind.UNSIGNED, slot)

            FrameVerdict.BAD_SIGNATURE -> mark(Kind.BAD_SIGNATURE, slot)

            FrameVerdict.TOO_MANY_STREAMS -> mark(Kind.TOO_MANY_STREAMS, slot)

            FrameVerdict.REPLAYED -> repeated(slot)

            // While the vehicle verifies, its clock is fine: the old frame is somebody else's, or another channel's.
            FrameVerdict.TOO_OLD ->
                if (fromAutopilot && !rule.isRecent(ageOf(Kind.VERIFIED, slot))) {
                    mark(Kind.CLOCK_BEHIND, slot)
                } else {
                    repeated(slot)
                }

            FrameVerdict.NO_KEY_NEEDED, FrameVerdict.OWN, FrameVerdict.KEY_UNAVAILABLE -> Unit
        }
    }

    private fun repeated(slot: Int) {
        val warns = rule.repeatWarns(
            sinceSecondBefore = ageOf(Kind.SECOND_LAST_REPEAT, slot),
            sinceWarned = ageOf(Kind.REPEATED, slot),
        )
        if (warns) mark(Kind.REPEATED, slot)
        times.set(indexOf(Kind.SECOND_LAST_REPEAT, slot), times.get(indexOf(Kind.LAST_REPEAT, slot)))
        mark(Kind.LAST_REPEAT, slot)
    }

    private fun mark(kind: Kind, slot: Int) = times.set(indexOf(kind, slot), start.elapsedNow().inWholeNanoseconds)

    private fun ageOf(kind: Kind, slot: Int): Duration? {
        val at = times.get(indexOf(kind, slot))
        return if (at == NEVER) null else start.elapsedNow() - at.nanoseconds
    }

    private enum class Kind {
        VERIFIED,
        SIGNED_WITHOUT_KEY,
        CLOCK_BEHIND,
        BAD_SIGNATURE,
        UNSIGNED,
        TOO_MANY_STREAMS,

        /** The last repeat worth a warning; the next two only find the third within the rule's time. */
        REPEATED,
        LAST_REPEAT,
        SECOND_LAST_REPEAT,
    }

    private companion object {
        /** No vehicle has the system ID 0: it is MAVLink's broadcast. */
        const val ANY_VEHICLE = 0
        const val SYSTEM_IDS = 256
        const val NEVER = -1L
        val REJECTIONS = mapOf(
            FrameRejection.BAD_SIGNATURE to Kind.BAD_SIGNATURE,
            FrameRejection.UNSIGNED to Kind.UNSIGNED,
            FrameRejection.REPEATED to Kind.REPEATED,
            FrameRejection.TOO_MANY_STREAMS to Kind.TOO_MANY_STREAMS,
        )

        fun indexOf(kind: Kind, slot: Int) = kind.ordinal * SYSTEM_IDS + slot

        fun forget(times: AtomicLongArray) = repeat(times.length()) { times.set(it, NEVER) }
    }
}
