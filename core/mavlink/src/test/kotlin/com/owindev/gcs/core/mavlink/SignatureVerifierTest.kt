package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.RawFrame.UnknownMessage
import com.owindev.gcs.core.mavlink.SignatureResult.BAD_SIGNATURE
import com.owindev.gcs.core.mavlink.SignatureResult.REPLAYED
import com.owindev.gcs.core.mavlink.SignatureResult.TOO_MANY_STREAMS
import com.owindev.gcs.core.mavlink.SignatureResult.TOO_OLD
import com.owindev.gcs.core.mavlink.SignatureResult.UNSIGNED
import com.owindev.gcs.core.mavlink.SignatureResult.VERIFIED
import com.owindev.gcs.core.testing.readFixture
import java.security.MessageDigest
import kotlin.random.Random
import org.amshove.kluent.AnyException
import org.amshove.kluent.invoking
import org.amshove.kluent.shouldBeEqualTo
import org.amshove.kluent.shouldNotThrow
import org.amshove.kluent.shouldThrow
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * Signature tests from a signed SITL session and frames signed by pymavlink (see `src/test/resources/README.md`,
 * "Signatures").
 */
class SignatureVerifierTest {

    private lateinit var verifier: SignatureVerifier

    @BeforeEach
    fun setUp() {
        verifier = SignatureVerifier(TEST_KEY)
    }

    @Tag("REQ-062")
    @Tag("REQ-063")
    @Test
    fun `GIVEN a signed SITL session with a reboot WHEN verifying THEN it accepts the frames pymavlink accepts`() {
        val records = TlogReader().read(readFixture(SESSION))

        val result = records.map { verifier.verify(rawFrame(it.frame), it.signingTime()) == VERIFIED }

        result shouldBeEqualTo sessionTable().map { it.last() == "accepted" }
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a signed SITL session already heard WHEN it is sent again THEN every signed frame is a replay`() {
        val records = TlogReader().read(readFixture(SESSION))
        records.forEach { verifier.verify(rawFrame(it.frame), it.signingTime()) }

        val result = records.map { verifier.verify(rawFrame(it.frame), it.signingTime()) }

        result shouldBeEqualTo sessionTable().map { if (it[LINK_COLUMN] == "-") UNSIGNED else REPLAYED }
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a signed SITL session WHEN verifying THEN the highest timestamp is the one pymavlink reads`() {
        val records = TlogReader().read(readFixture(SESSION))

        records.forEach { verifier.verify(rawFrame(it.frame), it.signingTime()) }

        verifier.highestTimestamp shouldBeEqualTo sessionTable().filter { it.last() == "accepted" }
            .maxOf { it[TIMESTAMP_COLUMN].toLong() }
    }

    @Tag("REQ-062")
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "now, VERIFIED",
        "other-key, BAD_SIGNATURE",
        "unsigned, UNSIGNED",
        "minute-behind, VERIFIED",
        "over-minute-behind, TOO_OLD",
    )
    fun `GIVEN nothing heard before WHEN verifying a frame THEN its result says why`(
        name: String,
        expected: SignatureResult,
    ) {
        val frame = signedFrame(name)

        val result = verifier.verify(frame, NOW)

        result shouldBeEqualTo expected
    }

    @Tag("REQ-062")
    @Test
    fun `GIVEN a signed frame WHEN any one of its bytes changes THEN it does not verify`() {
        val bytes = signedFrame("now").bytes

        val result = bytes.indices.filter { index ->
            val changed = bytes.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            SignatureVerifier(TEST_KEY).verify(rawFrame(changed), NOW) == VERIFIED
        }

        result shouldBeEqualTo emptyList()
    }

    @Tag("REQ-063")
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        "now, REPLAYED",
        "now-minus-1, REPLAYED",
        "over-minute-behind, REPLAYED",
        "now-plus-1, VERIFIED",
        "other-system, VERIFIED",
        "other-component, VERIFIED",
        "other-link, VERIFIED",
        "over-minute-behind-other-link, TOO_OLD",
    )
    fun `GIVEN a frame already verified WHEN another arrives THEN its own stream decides`(
        name: String,
        expected: SignatureResult,
    ) {
        verifier.verify(signedFrame("now"), NOW)

        val result = verifier.verify(signedFrame(name), NOW)

        result shouldBeEqualTo expected
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a stream already heard WHEN its clock is over a minute behind THEN a newer frame still verifies`() {
        verifier.verify(signedFrame("now"), NOW)

        val result = verifier.verify(signedFrame("now-plus-1"), NOW + 10 * MINUTE)

        result shouldBeEqualTo VERIFIED
    }

    // pymavlink 2.4.50 moves the stream's time before it checks the signature; the reference C code does not.
    @Tag("REQ-063")
    @Test
    fun `GIVEN a newer frame with another key WHEN the real one arrives THEN it still verifies`() {
        verifier.verify(signedFrame("now-minus-1"), NOW)
        verifier.verify(signedFrame("other-key-ahead"), NOW)

        val result = verifier.verify(signedFrame("now"), NOW)

        result shouldBeEqualTo VERIFIED
    }

    @Tag("REQ-063")
    @ParameterizedTest
    @ValueSource(strings = ["other-key-ahead", "over-minute-behind", "unsigned"])
    fun `GIVEN a frame that does not verify WHEN reading the highest timestamp THEN it has not moved`(name: String) {
        verifier.verify(signedFrame(name), NOW)

        val result = verifier.highestTimestamp

        result shouldBeEqualTo 0L
    }

    @Tag("REQ-063")
    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["now-minus-1", "over-minute-behind"])
    fun `GIVEN an older frame before or after the newest WHEN the newest is sent again THEN it is a replay`(
        older: String,
    ) {
        listOf("now-minus-1", "now", older).forEach { verifier.verify(signedFrame(it), NOW) }

        val result = verifier.verify(signedFrame("now"), NOW)

        result shouldBeEqualTo REPLAYED
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a frame too old WHEN it arrives again THEN it is still too old, so its stream was not remembered`() {
        val frame = signedFrame("over-minute-behind")

        val result = List(2) { verifier.verify(frame, NOW) }

        result shouldBeEqualTo listOf(TOO_OLD, TOO_OLD)
    }

    @Tag("REQ-063")
    @ParameterizedTest
    @CsvSource("${Long.MIN_VALUE}, VERIFIED", "-1, VERIFIED", "${Long.MAX_VALUE}, TOO_OLD")
    fun `GIVEN an extreme GCS clock WHEN verifying a new stream THEN the limit does not overflow`(
        gcsTimestamp: Long,
        expected: SignatureResult,
    ) {
        val frame = signedFrame("now")

        val result = verifier.verify(frame, gcsTimestamp)

        result shouldBeEqualTo expected
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a GCS clock behind the vehicle WHEN a new stream is a minute older THEN the vehicle's time counts`() {
        verifier.verify(signedFrame("now"), 0)

        val result = verifier.verify(signedFrame("over-minute-behind-other-link"), 0)

        result shouldBeEqualTo TOO_OLD
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN a frame older than the highest WHEN it verifies THEN the highest timestamp stays`() {
        verifier.verify(signedFrame("now"), NOW)
        verifier.verify(signedFrame("other-link"), NOW)

        val result = verifier.highestTimestamp

        result shouldBeEqualTo NOW
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN 16 streams heard WHEN a seventeenth arrives THEN it is refused and the others go on`() {
        val sixteen = listOf("now-minus-1", "now") + (1..15).map { "link-$it" }
        val heard = sixteen.map { verifier.verify(signedFrame(it), NOW) }

        val result = listOf("link-16", "now", "now-plus-1").map { verifier.verify(signedFrame(it), NOW) }

        heard.toSet() shouldBeEqualTo setOf(VERIFIED)
        result shouldBeEqualTo listOf(TOO_MANY_STREAMS, REPLAYED, VERIFIED)
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN 16 streams heard WHEN a new one is also too old THEN the full table is the reason`() {
        (1..16).forEach { verifier.verify(signedFrame("link-$it"), NOW) }

        val result = verifier.verify(signedFrame("over-minute-behind"), NOW)

        result shouldBeEqualTo TOO_MANY_STREAMS
    }

    @Tag("REQ-063")
    @Test
    fun `GIVEN frames that do not verify from many streams WHEN real ones arrive THEN they left no stream behind`() {
        val other = SignatureVerifier(OTHER_KEY)
        (1..17).forEach { other.verify(signedFrame("link-$it"), NOW) }

        val result = other.verify(signedFrame("other-key"), NOW)

        result shouldBeEqualTo VERIFIED
    }

    @Tag("REQ-062")
    @Test
    fun `GIVEN a signed frame with an unknown message ID WHEN verifying THEN it verifies`() {
        val frame = MavlinkParser(MavlinkMessages).parseRaw(readFixture("derived/scaled-pressure-signed.bin")).single()

        val result = verifier.verify(frame, 0)

        (frame is UnknownMessage) shouldBeEqualTo true
        result shouldBeEqualTo VERIFIED
    }

    @Tag("REQ-012")
    @Test
    fun `GIVEN a signed frame cut short or with a byte more WHEN verifying THEN it is unsigned`() {
        val bytes = signedFrame("now").bytes
        val wrongLengths = (bytes.indices).map { bytes.copyOf(it) } + bytes.copyOf(bytes.size + 1)

        val result = wrongLengths.map { verifier.verify(rawFrame(it), NOW) }.toSet()

        result shouldBeEqualTo setOf(UNSIGNED)
    }

    @Tag("REQ-012")
    @Test
    fun `GIVEN real MAVLink 1 frames WHEN verifying THEN they are unsigned`() {
        val frames = TlogReader().read(readFixture("tlog/mission-planner.tlog")).map { it.frame }
            .filter { it[0] == 0xFE.toByte() }

        val result = frames.map { verifier.verify(rawFrame(it), NOW) }.toSet()

        result shouldBeEqualTo setOf(UNSIGNED)
    }

    @Tag("REQ-012")
    @Test
    fun `GIVEN random whole frames, half of them signed, WHEN verifying THEN nothing throws`() {
        val random = Random(SEED)
        val frames = List(RANDOM_FRAMES) { randomFrame(random, signed = it % 2 == 0) }

        val result = frames.map { verifier.verify(rawFrame(it), random.nextLong()) }

        result.count { it == BAD_SIGNATURE } shouldBeEqualTo RANDOM_FRAMES / 2
        result.contains(UNSIGNED) shouldBeEqualTo false
    }

    @Tag("REQ-012")
    @Test
    fun `GIVEN random bytes WHEN verifying THEN nothing throws`() {
        val random = Random(SEED)

        val result = invoking {
            repeat(RANDOM_FRAMES) { verifier.verify(rawFrame(random.nextBytes(random.nextInt(300))), NOW) }
        }

        result shouldNotThrow AnyException
    }

    @Tag("REQ-062")
    @Test
    fun `GIVEN a key changed by its owner afterwards WHEN verifying THEN the verifier keeps its own copy`() {
        val key = TEST_KEY.copyOf()
        val ownCopy = SignatureVerifier(key)
        key.fill(0)

        val result = ownCopy.verify(signedFrame("now"), NOW)

        result shouldBeEqualTo VERIFIED
    }

    @Tag("REQ-062")
    @ParameterizedTest
    @ValueSource(ints = [0, 31, 33])
    fun `GIVEN a key that is not 32 bytes WHEN building a verifier THEN it is refused`(length: Int) {
        val result = invoking { SignatureVerifier(ByteArray(length)) }

        result shouldThrow IllegalArgumentException::class
    }

    // The verifier reads only the bytes, so the message ID here does not matter.
    private fun rawFrame(bytes: ByteArray): RawFrame = UnknownMessage(messageId = 0, bytes)

    private fun signedFrame(name: String): RawFrame = rawFrame(FRAMES.getValue(name))

    private fun randomFrame(random: Random, signed: Boolean): ByteArray {
        val length = random.nextInt(256)
        val bytes = random.nextBytes(length + 25)
        bytes[0] = 0xFD.toByte()
        bytes[1] = length.toByte()
        bytes[2] = 1
        if (signed) {
            val hashed = bytes.copyOf(bytes.size - 6)
            MessageDigest.getInstance("SHA-256").digest(TEST_KEY + hashed).copyInto(bytes, hashed.size, 0, 6)
        }
        return bytes
    }

    private fun sessionTable(): List<List<String>> = lines("signing/session.tsv").map { it.split("\t") }

    private fun TlogRecord.signingTime(): Long = timestampMicros / MICROS_PER_UNIT - SIGNING_EPOCH

    private companion object {
        const val SESSION = "signing/session.tlog"
        const val LINK_COLUMN = 3
        const val TIMESTAMP_COLUMN = 4
        const val NOW = 0x89ABCDEF0123
        const val MINUTE = 6_000_000L
        const val MICROS_PER_UNIT = 10L
        const val SIGNING_EPOCH = 1_420_070_400L * 100_000
        const val SEED = 206
        const val RANDOM_FRAMES = 10_000
        val TEST_KEY = ByteArray(32) { it.toByte() }
        val OTHER_KEY = ByteArray(32) { (it + 1).toByte() }
        val FRAMES = lines("signing/frames.tsv").associate { line ->
            val (name, hex) = line.split("\t")
            name to hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }

        fun lines(path: String): List<String> = String(readFixture(path), Charsets.UTF_8).trimEnd().lines()
    }
}
