package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.KeyChangeResult
import com.owindev.gcs.core.domain.signing.LinkSecurityRule
import com.owindev.gcs.core.domain.time.DeviceClock
import com.owindev.gcs.data.vehicle.state.ActiveVehicle
import io.mockk.Runs as runs
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** With no key by default: every frame leaves as it is, as for a link that was never signed. */
internal fun linkSigning(active: ActiveKey = ActiveKey.None, clock: SigningClock = mockk()): LinkSigning =
    LinkSigning(MutableStateFlow(LinkKeys(active)), clock)

/** With no key by default: every frame is taken, as by a link that was never signed. */
// Mirrors the gate's constructor, one parameter each.
@Suppress("LongParameterList")
internal fun linkGate(
    keys: StateFlow<LinkKeys> = MutableStateFlow(LinkKeys(ActiveKey.None)),
    clock: SigningClock = idleClock(),
    activeVehicle: ActiveVehicle = ActiveVehicle(),
    tally: FrameTally = FrameTally(DeviceClock(TimeSource.Monotonic)),
    times: FrameTimes = FrameTimes(DeviceClock(TimeSource.Monotonic), LinkSecurityRule()),
    scope: CoroutineScope = CoroutineScope(Dispatchers.Unconfined),
    activate: suspend (ByteArray) -> KeyChangeResult = { KeyChangeResult.DONE },
): LinkGate = LinkGate(keys, clock, activeVehicle, tally, times, scope, activate)

private fun idleClock(): SigningClock {
    val clock: SigningClock = mockk()
    coEvery { clock.load() } just runs
    return clock
}

/** A signing clock on a device whose own clock is stopped [at], storing at once in [directory]. */
internal fun signingClock(directory: File, at: Instant): SigningClock =
    SigningClock(directory, Clock.fixed(at, ZoneOffset.UTC), CoroutineScope(Dispatchers.Unconfined))
