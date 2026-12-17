package com.owindev.gcs.core.domain.signing

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-068")
class LinkSecurityRuleTest {

    private lateinit var rule: LinkSecurityRule

    @BeforeEach
    fun setUp() {
        rule = LinkSecurityRule()
    }

    @Test
    fun `GIVEN no active key WHEN the vehicle signs THEN it is signed and not verified, never signed`() {
        val ages = FrameAges(verified = 0.seconds, signedWithoutKey = 0.seconds)

        val result = NO_ACTIVE_KEY.map { rule.judge(it, ages) }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.SIGNED_NOT_VERIFIED }
    }

    @Test
    fun `GIVEN no active key WHEN no signed frame came THEN it is unsigned`() {
        val ages = FrameAges(verified = 0.seconds)

        val result = NO_ACTIVE_KEY.map { rule.judge(it, ages) }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.UNSIGNED }
    }

    @Test
    fun `GIVEN an active key WHEN nothing verified came THEN nothing is verified`() {
        val ages = FrameAges(signedWithoutKey = 0.seconds)

        val result = ACTIVE_KEY.map { rule.judge(it, ages) }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.NOTHING_VERIFIED }
    }

    @Test
    fun `GIVEN an active key WHEN 3 s pass since the last verified frame THEN it stops being signed`() {
        val ages = listOf(2_999.milliseconds, 3.seconds).map { FrameAges(verified = it) }

        val result = ACTIVE_KEY.map { key -> ages.map { rule.judge(key, it) } }

        result shouldBeEqualTo List(2) { listOf(LinkSecurityStatus.SIGNED, LinkSecurityStatus.NOTHING_VERIFIED) }
    }

    @Test
    fun `GIVEN no active key WHEN 3 s pass since the last signed frame THEN it is unsigned`() {
        val ages = listOf(2_999.milliseconds, 3.seconds).map { FrameAges(signedWithoutKey = it) }

        val result = ages.map { rule.judge(SigningKeyState.NONE, it) }

        result shouldBeEqualTo listOf(LinkSecurityStatus.SIGNED_NOT_VERIFIED, LinkSecurityStatus.UNSIGNED)
    }

    @Test
    fun `GIVEN a key not read or unreadable WHEN frames keep coming THEN only the key is told`() {
        val ages = FrameAges(verified = 0.seconds, signedWithoutKey = 0.seconds)
        val keys = listOf(
            SigningKeyState.LOADING,
            SigningKeyState.UNREADABLE,
            SigningKeyState.UNREADABLE_NEW_WAITING,
        )

        val result = keys.map { rule.judge(it, ages) }

        result shouldBeEqualTo listOf(
            LinkSecurityStatus.UNKNOWN,
            LinkSecurityStatus.KEY_UNREADABLE,
            LinkSecurityStatus.KEY_UNREADABLE,
        )
    }

    private companion object {
        val NO_ACTIVE_KEY = listOf(SigningKeyState.NONE, SigningKeyState.WAITING)
        val ACTIVE_KEY = listOf(SigningKeyState.ACTIVE, SigningKeyState.ACTIVE_NEW_WAITING)
    }
}
