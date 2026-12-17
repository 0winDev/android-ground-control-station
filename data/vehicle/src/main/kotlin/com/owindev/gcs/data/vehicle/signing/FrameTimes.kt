package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.FrameAges
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.core.domain.vehicle.SystemId
import java.util.concurrent.atomic.AtomicLongArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * When the last live frame of each kind came from an autopilot, by the system ID it says (REQ-068), in a fixed space
 * whatever IDs are made up. [arrived] and [clear] are called from the receive loop only; [of] from any thread.
 */
@Singleton
internal class FrameTimes @Inject constructor(clock: DeviceClock) {

    private val start = clock.markNow()
    private val verified = AtomicLongArray(SYSTEM_IDS)
    private val signedWithoutKey = AtomicLongArray(SYSTEM_IDS)

    init {
        clear()
    }

    /** [systemId] is what the frame says, true or not. */
    fun arrived(verdict: FrameVerdict, systemId: Int) {
        val times = when (verdict) {
            FrameVerdict.VERIFIED -> verified
            FrameVerdict.NOT_VERIFIED -> signedWithoutKey
            else -> return
        }
        val now = start.elapsedNow().inWholeNanoseconds
        times.set(systemId, now)
        times.set(ANY_VEHICLE, now)
    }

    /** What came under another key says nothing of the one now. */
    fun clear() = repeat(SYSTEM_IDS) {
        verified.set(it, NEVER)
        signedWithoutKey.set(it, NEVER)
    }

    /** Of [systemId]'s frames, or of any vehicle's while there is no active one. */
    fun of(systemId: SystemId?): FrameAges {
        val slot = systemId?.value ?: ANY_VEHICLE
        return FrameAges(verified = verified.ageAt(slot), signedWithoutKey = signedWithoutKey.ageAt(slot))
    }

    private fun AtomicLongArray.ageAt(slot: Int): Duration? {
        val at = get(slot)
        return if (at == NEVER) null else start.elapsedNow() - at.nanoseconds
    }

    private companion object {
        /** No vehicle has the system ID 0: it is MAVLink's broadcast. */
        const val ANY_VEHICLE = 0
        const val SYSTEM_IDS = 256
        const val NEVER = -1L
    }
}
