package com.owindev.gcs.core.domain.signing

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How long ago the last live frame of each kind came from the vehicle's autopilot, `null` for none (REQ-068). */
data class FrameAges(val verified: Duration? = null, val signedWithoutKey: Duration? = null)

/** What the key and the frames that came lately say of the link (REQ-068). */
class LinkSecurityRule {

    fun judge(key: SigningKeyState, ages: FrameAges): LinkSecurityStatus = when (key) {
        SigningKeyState.LOADING -> LinkSecurityStatus.UNKNOWN

        SigningKeyState.NONE, SigningKeyState.WAITING ->
            if (isRecent(ages.signedWithoutKey)) {
                LinkSecurityStatus.SIGNED_NOT_VERIFIED
            } else {
                LinkSecurityStatus.UNSIGNED
            }

        SigningKeyState.ACTIVE, SigningKeyState.ACTIVE_NEW_WAITING ->
            if (isRecent(ages.verified)) LinkSecurityStatus.SIGNED else LinkSecurityStatus.NOTHING_VERIFIED

        SigningKeyState.UNREADABLE, SigningKeyState.UNREADABLE_NEW_WAITING -> LinkSecurityStatus.KEY_UNREADABLE
    }

    private fun isRecent(age: Duration?): Boolean = age != null && age < RECENT

    companion object {
        /** The link's own timeout (REQ-017): three of the vehicle's 1 Hz HEARTBEATs. */
        val RECENT: Duration = 3.seconds
    }
}
