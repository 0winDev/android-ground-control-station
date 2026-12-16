package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.RawFrame.Valid
import com.owindev.gcs.core.mavlink.SignatureResult.VERIFIED
import com.owindev.gcs.core.testing.readFixture
import org.amshove.kluent.invoking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotContain
import org.amshove.kluent.shouldThrow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * Signing tests from real frames the app sent in SITL and the same frames signed by pymavlink (see
 * `src/test/resources/README.md`, "Signing and unsigning").
 */
@Tag("REQ-064")
class FrameSignerTest {

    private lateinit var signer: FrameSigner

    @BeforeEach
    fun setUp() {
        signer = FrameSigner(TEST_KEY, GCS_LINK_ID)
    }

    @Tag("REQ-062")
    @ParameterizedTest(name = "{0}")
    @MethodSource("outgoing")
    fun `GIVEN a real frame of the app WHEN signing it THEN the bytes are the ones pymavlink signs`(sent: Outgoing) {
        val frameSigner = FrameSigner(TEST_KEY, sent.linkId)

        val result = frameSigner.sign(sent.unsigned, sent.timestamp)

        result.asList() shouldBeEqualTo sent.signed.asList()
    }

    @Test
    fun `GIVEN a frame WHEN signing it THEN the frame given is not changed`() {
        val frame = heartbeat()

        signer.sign(frame, TIMESTAMP)

        frame.asList() shouldBeEqualTo heartbeat().asList()
    }

    @Test
    fun `GIVEN two frames signed in a row WHEN signing the first again THEN nothing is left of the second`() {
        val first = signer.sign(heartbeat(), TIMESTAMP)
        signer.sign(outgoing().last().unsigned, TIMESTAMP + 1)

        val result = signer.sign(heartbeat(), TIMESTAMP)

        result.asList() shouldBeEqualTo first.asList()
    }

    @Tag("REQ-062")
    @Test
    fun `GIVEN every real frame signed WHEN parsing and verifying them THEN they are valid and verified`() {
        val verifier = SignatureVerifier(TEST_KEY)
        val frames = outgoing().map { it.unsigned }.distinctBy { it.asList() }

        val result = frames.mapIndexed { index, frame ->
            val parsed = MavlinkParser(MavlinkMessages).parseRaw(signer.sign(frame, TIMESTAMP + index)).single()
            parsed is Valid && verifier.verify(parsed, TIMESTAMP) == VERIFIED
        }

        result shouldBeEqualTo List(SENT_BY_THE_APP) { true }
    }

    @ParameterizedTest
    @ValueSource(longs = [Long.MIN_VALUE, -1, 0x1_0000_0000_0000, Long.MAX_VALUE])
    fun `GIVEN a timestamp outside 48 bits WHEN signing THEN it is refused`(timestamp: Long) {
        val frame = heartbeat()

        val result = invoking { signer.sign(frame, timestamp) }

        result shouldThrow IllegalArgumentException::class
    }

    @ParameterizedTest
    @ValueSource(ints = [-1, 256])
    fun `GIVEN a link ID outside one byte WHEN building a signer THEN it is refused`(linkId: Int) {
        val result = invoking { FrameSigner(TEST_KEY, linkId) }

        result shouldThrow IllegalArgumentException::class
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 31, 33])
    fun `GIVEN a key that is not 32 bytes WHEN building a signer THEN it is refused`(length: Int) {
        val result = invoking { FrameSigner(ByteArray(length), GCS_LINK_ID) }

        result shouldThrow IllegalArgumentException::class
    }

    @Test
    fun `GIVEN an all-zero key WHEN building a signer or a verifier THEN it is refused`() {
        val builders = listOf({ FrameSigner(ByteArray(32), GCS_LINK_ID) }, { SignatureVerifier(ByteArray(32)) })

        val result = builders.count { runCatching(it).exceptionOrNull() is IllegalArgumentException }

        result shouldBeEqualTo 2
    }

    @Test
    fun `GIVEN a key changed by its owner afterwards WHEN signing THEN the signer keeps its own copy`() {
        val key = TEST_KEY.copyOf()
        val ownCopy = FrameSigner(key, GCS_LINK_ID)
        key.fill(0)

        val result = ownCopy.sign(heartbeat(), TIMESTAMP)

        result.asList() shouldBeEqualTo signer.sign(heartbeat(), TIMESTAMP).asList()
    }

    @Test
    fun `GIVEN bytes that are not one whole frame WHEN signing THEN they are refused`() {
        val frame = heartbeat()
        val broken = frame.indices.map { frame.copyOf(it) } + listOf(frame + 0, frame + frame)

        val result = broken.count {
            runCatching { signer.sign(it, TIMESTAMP) }.exceptionOrNull() is IllegalArgumentException
        }

        result shouldBeEqualTo broken.size
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(
        strings = [
            "derived/heartbeat-signed.bin",
            "derived/heartbeat-unknown-incompat.bin",
            "unknown/scaled-pressure.bin",
            "derived/setup-signing.bin",
        ],
    )
    fun `GIVEN a signed frame, an unknown flag or a message the codec does not send WHEN signing THEN it is refused`(
        path: String,
    ) {
        val frame = readFixture(path)

        val result = invoking { signer.sign(frame, TIMESTAMP) }

        result shouldThrow IllegalArgumentException::class
    }

    @Test
    fun `GIVEN a real MAVLink 1 frame with zeros where MAVLink 2 has its ID WHEN signing THEN it is refused`() {
        val frame = TlogReader().read(readFixture("tlog/mission-planner.tlog")).map { it.frame }
            .first { it[0] == 0xFE.toByte() && listOf(2, 7, 8, 9).all { index -> it[index] == 0.toByte() } }

        val result = invoking { signer.sign(frame, TIMESTAMP) }

        result shouldThrow IllegalArgumentException::class
    }

    @Tag("REQ-065")
    @Test
    fun `GIVEN the types that hold the key WHEN printing them THEN the key is not there`() {
        val key = ByteArray(32) { 0x5A }

        val result = listOf(FrameSigner(key, GCS_LINK_ID), SignatureVerifier(key), SignatureHash(key)).joinToString()

        result.lowercase() shouldNotContain "5a5a"
        result shouldNotContain "90, 90"
    }

    private fun heartbeat(): ByteArray = outgoing().first().unsigned

    class Outgoing(
        val messageId: Int,
        val linkId: Int,
        val timestamp: Long,
        val unsigned: ByteArray,
        val signed: ByteArray,
    ) {
        override fun toString(): String = "message $messageId, link $linkId, timestamp $timestamp"
    }

    private companion object {
        const val GCS_LINK_ID = 100
        const val TIMESTAMP = 0x89ABCDEF0123
        const val SENT_BY_THE_APP = 9
        val TEST_KEY = ByteArray(32) { it.toByte() }

        @JvmStatic
        fun outgoing(): List<Outgoing> =
            String(readFixture("signing/outgoing.tsv"), Charsets.UTF_8).trimEnd().lines().map { line ->
                val fields = line.split("\t")
                Outgoing(
                    messageId = fields[0].toInt(),
                    linkId = fields[1].toInt(),
                    timestamp = fields[2].toLong(),
                    unsigned = bytes(fields[3]),
                    signed = bytes(fields[4]),
                )
            }

        fun bytes(hex: String): ByteArray = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
