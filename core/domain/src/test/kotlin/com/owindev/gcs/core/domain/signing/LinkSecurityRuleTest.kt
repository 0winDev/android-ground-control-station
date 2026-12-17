package com.owindev.gcs.core.domain.signing

import kotlin.time.Duration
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

        val result = NO_ACTIVE_KEY.map { rule.judge(it, ages).status }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.SIGNED_NOT_VERIFIED }
    }

    @Test
    fun `GIVEN no active key WHEN no signed frame came THEN it is unsigned`() {
        val ages = FrameAges(verified = 0.seconds)

        val result = NO_ACTIVE_KEY.map { rule.judge(it, ages).status }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.UNSIGNED }
    }

    @Test
    fun `GIVEN an active key WHEN nothing verified came THEN nothing is verified`() {
        val ages = FrameAges(signedWithoutKey = 0.seconds)

        val result = ACTIVE_KEY.map { rule.judge(it, ages).status }

        result shouldBeEqualTo List(2) { LinkSecurityStatus.NOTHING_VERIFIED }
    }

    @Test
    fun `GIVEN an active key WHEN 3 s pass since the last verified frame THEN it stops being signed`() {
        val ages = listOf(2_999.milliseconds, 3.seconds).map { FrameAges(verified = it) }

        val result = ACTIVE_KEY.map { key -> ages.map { rule.judge(key, it).status } }

        result shouldBeEqualTo List(2) { listOf(LinkSecurityStatus.SIGNED, LinkSecurityStatus.NOTHING_VERIFIED) }
    }

    @Test
    fun `GIVEN no active key WHEN 3 s pass since the last signed frame THEN it is unsigned`() {
        val ages = listOf(2_999.milliseconds, 3.seconds).map { FrameAges(signedWithoutKey = it) }

        val result = ages.map { rule.judge(SigningKeyState.NONE, it).status }

        result shouldBeEqualTo listOf(LinkSecurityStatus.SIGNED_NOT_VERIFIED, LinkSecurityStatus.UNSIGNED)
    }

    @Test
    fun `GIVEN a key not read or unreadable WHEN frames of every kind come THEN only the key is told`() {
        val keys = listOf(SigningKeyState.LOADING, SigningKeyState.UNREADABLE, SigningKeyState.UNREADABLE_NEW_WAITING)

        val result = keys.map { rule.judge(it, EVERY_KIND) }

        result shouldBeEqualTo listOf(
            LinkSecurity(LinkSecurityStatus.UNKNOWN),
            LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE),
            LinkSecurity(LinkSecurityStatus.KEY_UNREADABLE, keyWaiting = true),
        )
    }

    @Test
    fun `GIVEN each state of the keys WHEN judged THEN a waiting key is told, whatever the active one is`() {
        val result = SigningKeyState.entries.filter { rule.judge(it, FrameAges()).keyWaiting }

        result shouldBeEqualTo listOf(
            SigningKeyState.WAITING,
            SigningKeyState.ACTIVE_NEW_WAITING,
            SigningKeyState.UNREADABLE_NEW_WAITING,
        )
    }

    @Test
    fun `GIVEN no active key WHEN frames were rejected before THEN nothing is warned of`() {
        val result = NO_ACTIVE_KEY.map { rule.judge(it, EVERY_KIND) }

        result.map { it.rejection } shouldBeEqualTo listOf(null, null)
        result.map { it.clockBehind } shouldBeEqualTo listOf(false, false)
    }

    @Test
    fun `GIVEN a signed link WHEN a frame is rejected THEN the reason is told for 10 s and it stays signed`() {
        val ages = listOf(9_999.milliseconds, 10.seconds).map {
            FrameAges(verified = 0.seconds, rejected = mapOf(FrameRejection.UNSIGNED to it))
        }

        val result = ages.map { rule.judge(SigningKeyState.ACTIVE, it) }

        result shouldBeEqualTo listOf(
            LinkSecurity(LinkSecurityStatus.SIGNED, rejection = FrameRejection.UNSIGNED),
            LinkSecurity(LinkSecurityStatus.SIGNED),
        )
    }

    @Test
    fun `GIVEN several reasons WHEN judged THEN the same one is told first, whichever came last`() {
        val reasons = listOf(
            FrameRejection.TOO_MANY_STREAMS,
            FrameRejection.REPEATED,
            FrameRejection.UNSIGNED,
            FrameRejection.BAD_SIGNATURE,
        )
        val ages = reasons.indices.map { last ->
            FrameAges(rejected = reasons.take(last + 1).withIndex().associate { (i, reason) -> reason to i.seconds })
        }

        val result = ages.map { rule.judge(SigningKeyState.ACTIVE, it).rejection }

        result shouldBeEqualTo reasons
    }

    @Test
    fun `GIVEN a vehicle whose clock is behind WHEN nothing verifies THEN it is told for 10 s`() {
        val ages = listOf(9_999.milliseconds, 10.seconds).map { FrameAges(clockBehind = it) }

        val result = ages.map { rule.judge(SigningKeyState.ACTIVE, it).clockBehind }

        result shouldBeEqualTo listOf(true, false)
    }

    @Test
    fun `GIVEN a vehicle whose clock was behind WHEN it verifies THEN its clock is no longer told`() {
        val ages = FrameAges(verified = 0.seconds, clockBehind = 1.seconds)

        val result = rule.judge(SigningKeyState.ACTIVE, ages)

        result shouldBeEqualTo LinkSecurity(LinkSecurityStatus.SIGNED)
    }

    @Test
    fun `GIVEN a vehicle that caught up WHEN its link is lost THEN its clock is not told, unless behind again`() {
        val ages = listOf(
            FrameAges(verified = 4.seconds, clockBehind = 5.seconds),
            FrameAges(verified = 5.seconds, clockBehind = 4.seconds),
        )

        val result = ages.map { rule.judge(SigningKeyState.ACTIVE, it).clockBehind }

        result shouldBeEqualTo listOf(false, true)
    }

    @Test
    fun `GIVEN repeated frames WHEN fewer than three come within 10 s and no warning is held THEN none warns`() {
        val cases = listOf<Pair<Duration?, Duration?>>(
            9_999.milliseconds to null,
            null to 9_999.milliseconds,
            null to null,
            10.seconds to 10.seconds,
        )

        val result = cases.map { (second, warned) -> rule.repeatWarns(second, warned) }

        result shouldBeEqualTo listOf(true, true, false, false)
    }

    private companion object {
        val NO_ACTIVE_KEY = listOf(SigningKeyState.NONE, SigningKeyState.WAITING)
        val ACTIVE_KEY = listOf(SigningKeyState.ACTIVE, SigningKeyState.ACTIVE_NEW_WAITING)
        val EVERY_KIND = FrameAges(
            verified = 0.seconds,
            signedWithoutKey = 0.seconds,
            clockBehind = 0.seconds,
            rejected = FrameRejection.entries.associateWith { 0.seconds },
        )
    }
}
