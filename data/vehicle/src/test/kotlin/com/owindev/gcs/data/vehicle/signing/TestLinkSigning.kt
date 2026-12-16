package com.owindev.gcs.data.vehicle.signing

import io.mockk.mockk
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow

/** With no key by default: every frame leaves as it is, as for a link that was never signed. */
internal fun linkSigning(active: ActiveKey = ActiveKey.None, clock: SigningClock = mockk()): LinkSigning =
    LinkSigning(MutableStateFlow(LinkKeys(active)), clock)

/** A signing clock on a device whose own clock is stopped [at], storing at once in [directory]. */
internal fun signingClock(directory: File, at: Instant): SigningClock =
    SigningClock(directory, Clock.fixed(at, ZoneOffset.UTC), CoroutineScope(Dispatchers.Unconfined))
