package com.owindev.gcs.core.domain.signing

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * How long ago the last frame of each kind came from the vehicle, `null` for none (REQ-068). [verified] and
 * [signedWithoutKey] count its autopilot alone; [rejected] every frame with its system ID.
 */
data class FrameAges(
    val verified: Duration? = null,
    val signedWithoutKey: Duration? = null,
    val clockBehind: Duration? = null,
    val rejected: Map<FrameRejection, Duration> = emptyMap(),
)

/**
 * What the link's signatures mean for the operator (REQ-068). A warning is held for [REJECTION_HOLD] after the last
 * frame behind it, so that a flood shows as one steady warning, and then ends by itself.
 */
class LinkSecurityRule {

    fun judge(key: SigningKeyState, ages: FrameAges): LinkSecurity = when (key) {
        SigningKeyState.LOADING -> LinkSecurity.UNKNOWN
        SigningKeyState.NONE -> withoutKey(ages)
        SigningKeyState.WAITING -> withoutKey(ages).copy(keyWaiting = true)
        SigningKeyState.ACTIVE -> withKey(ages)
        SigningKeyState.ACTIVE_NEW_WAITING -> withKey(ages).copy(keyWaiting = true)
        SigningKeyState.UNREADABLE -> LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE)
        SigningKeyState.UNREADABLE_NEW_WAITING -> LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE, keyWaiting = true)
    }

    /** Whether a frame [age] old still says what the link is like now. */
    fun isRecent(age: Duration?): Boolean = age != null && age < RECENT

    /**
     * Whether a repeated frame is worth a warning: UDP alone can repeat or reorder one, so only the third within
     * [REJECTION_HOLD] is, or any other while the warning is still held. [sinceSecondBefore] is the age of the second
     * one before it, and [sinceWarned] that of the last one worth a warning.
     */
    fun repeatWarns(sinceSecondBefore: Duration?, sinceWarned: Duration?): Boolean =
        isHeld(sinceSecondBefore) || isHeld(sinceWarned)

    private fun withoutKey(ages: FrameAges) = LinkSecurity(
        if (isRecent(ages.signedWithoutKey)) LinkSecurityStatus.SIGNED_NOT_VERIFIED else LinkSecurityStatus.UNSIGNED,
    )

    private fun withKey(ages: FrameAges): LinkSecurity {
        val verified = isRecent(ages.verified)
        return LinkSecurity(
            status = if (verified) LinkSecurityStatus.SIGNED else LinkSecurityStatus.NOTHING_VERIFIED,
            rejection = FrameRejection.entries.firstOrNull { isHeld(ages.rejected[it]) },
            clockBehind = !verified && isHeld(ages.clockBehind) && !ages.caughtUp(),
        )
    }

    /** Whether the vehicle verified after it was last heard behind. */
    private fun FrameAges.caughtUp(): Boolean = verified != null && clockBehind != null && verified < clockBehind

    private fun isHeld(age: Duration?): Boolean = age != null && age < REJECTION_HOLD

    companion object {
        /** The link's own timeout (REQ-017): three of the vehicle's 1 Hz HEARTBEATs. */
        val RECENT: Duration = 3.seconds

        val REJECTION_HOLD: Duration = 10.seconds
    }
}
