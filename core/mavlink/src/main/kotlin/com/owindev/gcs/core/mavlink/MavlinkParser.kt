package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_START
import com.owindev.gcs.core.mavlink.MavlinkFraming.COMPAT_FLAGS_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.COMPONENT_ID_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.INCOMPAT_FLAGS_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.LEN_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAVLINK2_HEADER_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAVLINK2_START_BYTE
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAX_FRAME_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.MESSAGE_ID_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.SEQUENCE_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNATURE_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNED_FLAG
import com.owindev.gcs.core.mavlink.MavlinkFraming.SYSTEM_ID_INDEX
import com.owindev.gcs.core.mavlink.RawFrame.UnknownMessage
import com.owindev.gcs.core.mavlink.RawFrame.Valid

/**
 * Extracts MAVLink 2 frames from a stream of datagrams (https://mavlink.io/en/guide/serialization.html).
 *
 * Frames may be split across datagrams, several may share one, and noise may sit between them. Bad
 * input is dropped and counted in [stats], never thrown (REQ-012):
 * - an unsupported incompatibility flag, LEN 0 or a bad checksum means LEN cannot be trusted, so only
 *   the start marker is dropped and the bytes already buffered are scanned again for the next one.
 *   LEN 0 is invalid because "The first byte of the payload is never truncated, even if the payload
 *   consists entirely of zeros" (serialization.html, Empty-Byte Payload Truncation); the same page's
 *   "minimum packet length is 12 bytes for acknowledgment packets without payload" names no message;
 * - an unknown message ID cannot be validated, so the whole frame is delimited by its LEN, as the
 *   reference C library does: [parse] skips it, [parseRaw] hands it out as bytes only (ADR 0006); a
 *   `0xFD` inside its payload starts no false frame. The cost: a false
 *   `0xFD` in noise that reads as an unknown message skips up to one maximum frame unchecked, losing
 *   any real frame inside that span (those bytes count in [ParserStats.unknownMessageId], not in
 *   [ParserStats.skippedBytes]).
 *
 * MAVLink 1 frames are not parsed: their bytes are skipped while searching for a start marker. The
 * signature of a signed frame is extracted but not verified here: [SignatureVerifier] does.
 *
 * The buffer is fixed at the largest possible frame, so a corrupted LEN can neither grow memory nor
 * make the parser wait for more than one frame's worth of bytes. One parser per link, used from one
 * coroutine: it keeps state between calls and is not thread-safe.
 *
 * @param crcExtraLookup must return CRC_EXTRA values in 0..255 (they come from the codec's message table).
 */
// One small function per step of a frame, so each can be reviewed on its own.
@Suppress("TooManyFunctions")
class MavlinkParser(private val crcExtraLookup: CrcExtraLookup) {

    private val buffer = ByteArray(MAX_FRAME_LENGTH)
    private var buffered = 0
    private var badChecksum = 0L
    private var unknownMessageId = 0L
    private var unsupportedIncompatFlags = 0L
    private var skippedBytes = 0L
    private var emptyPayload = 0L

    /** What has been dropped so far. */
    val stats: ParserStats
        get() = ParserStats(
            badChecksum = badChecksum,
            unknownMessageId = unknownMessageId,
            unsupportedIncompatFlags = unsupportedIncompatFlags,
            skippedBytes = skippedBytes,
            emptyPayload = emptyPayload,
        )

    /**
     * Feeds one datagram and returns the valid frames it completes, in order. Copies only each frame's payload and
     * signature, never its whole bytes.
     */
    fun parse(datagram: ByteArray): List<MavlinkFrame> = feed(
        datagram,
        onValid = { frame() },
        onUnknown = { null },
    )

    /**
     * Feeds one datagram and returns, with their exact bytes, the frames [parse] would return plus the frames with an
     * unknown message ID, for the flight log (ADR 0006); drops and counts the rest as [parse] does. It shares
     * [parse]'s state, so a stream goes through one of them only.
     */
    fun parseRaw(datagram: ByteArray): List<RawFrame> = feed(
        datagram,
        onValid = { length -> Valid(frame(), buffer.copyOfRange(0, length)) },
        onUnknown = { length -> UnknownMessage(messageId(), buffer.copyOfRange(0, length)) },
    )

    // Inline, with the list passed along instead of captured and created on the first frame kept, so neither the
    // per-byte loop nor a datagram without a kept frame allocates.
    private inline fun <T : Any> feed(
        datagram: ByteArray,
        onValid: (frameLength: Int) -> T?,
        onUnknown: (frameLength: Int) -> T?,
    ): List<T> {
        var frames: MutableList<T>? = null
        for (byte in datagram) {
            if (buffered == 0 && byte != MAVLINK2_START_BYTE) {
                skippedBytes++
                continue
            }
            buffer[buffered++] = byte
            frames = extractFrames(frames, onValid, onUnknown)
        }
        return frames ?: emptyList()
    }

    // The callbacks get the frame's length while it is still at the start of the buffer.
    private inline fun <T : Any> extractFrames(
        found: MutableList<T>?,
        onValid: (frameLength: Int) -> T?,
        onUnknown: (frameLength: Int) -> T?,
    ): MutableList<T>? {
        var frames = found
        while (buffered >= MAVLINK2_HEADER_LENGTH) {
            val incompatFlags = unsigned(INCOMPAT_FLAGS_INDEX)
            val payloadLength = unsigned(LEN_INDEX)
            if (headerRejected(incompatFlags, payloadLength)) {
                dropStartMarker()
                continue
            }
            val signatureLength = if (incompatFlags and SIGNED_FLAG != 0) SIGNATURE_LENGTH else 0
            val frameLength = MAVLINK2_HEADER_LENGTH + payloadLength + CHECKSUM_LENGTH + signatureLength
            if (buffered < frameLength) return frames
            val crcExtra = crcExtraLookup.crcExtraFor(messageId())
            when {
                crcExtra == null -> {
                    unknownMessageId++
                    frames = frames.plusKept(onUnknown(frameLength))
                    consume(frameLength)
                }

                !checksumMatches(payloadLength, crcExtra) -> {
                    badChecksum++
                    dropStartMarker()
                }

                else -> {
                    frames = frames.plusKept(onValid(frameLength))
                    consume(frameLength)
                }
            }
        }
        return frames
    }

    /** Counts and reports a header that alone proves LEN cannot be trusted. */
    private fun headerRejected(incompatFlags: Int, payloadLength: Int): Boolean = when {
        incompatFlags and SIGNED_FLAG.inv() != 0 -> {
            unsupportedIncompatFlags++
            true
        }

        payloadLength == 0 -> {
            emptyPayload++
            true
        }

        else -> false
    }

    private fun checksumMatches(payloadLength: Int, crcExtra: Int): Boolean {
        val checksumIndex = MAVLINK2_HEADER_LENGTH + payloadLength
        val computed = MavlinkCrc.compute(buffer, CHECKSUM_START, checksumIndex - CHECKSUM_START, crcExtra)
        val received = unsigned(checksumIndex) or (unsigned(checksumIndex + 1) shl Byte.SIZE_BITS)
        return computed == received
    }

    private fun frame(): MavlinkFrame {
        val incompatFlags = unsigned(INCOMPAT_FLAGS_INDEX)
        val payloadEnd = MAVLINK2_HEADER_LENGTH + unsigned(LEN_INDEX)
        val signatureStart = payloadEnd + CHECKSUM_LENGTH
        val signature = when (incompatFlags and SIGNED_FLAG) {
            0 -> null
            else -> buffer.copyOfRange(signatureStart, signatureStart + SIGNATURE_LENGTH)
        }
        return MavlinkFrame(
            sequence = unsigned(SEQUENCE_INDEX),
            systemId = unsigned(SYSTEM_ID_INDEX),
            componentId = unsigned(COMPONENT_ID_INDEX),
            messageId = messageId(),
            incompatFlags = incompatFlags,
            compatFlags = unsigned(COMPAT_FLAGS_INDEX),
            payload = buffer.copyOfRange(MAVLINK2_HEADER_LENGTH, payloadEnd),
            signature = signature,
        )
    }

    /** The message ID is 3 bytes, little-endian. */
    private fun messageId(): Int = unsigned(MESSAGE_ID_INDEX) or
        (unsigned(MESSAGE_ID_INDEX + 1) shl Byte.SIZE_BITS) or
        (unsigned(MESSAGE_ID_INDEX + 2) shl 2 * Byte.SIZE_BITS)

    /** Drops a rejected frame's start marker and scans the rest of the buffer for the next one. */
    private fun dropStartMarker() {
        skippedBytes++
        consume(1)
    }

    /** Removes [count] bytes from the front, then any bytes before the next start marker (skipped). */
    private fun consume(count: Int) {
        var next = count
        while (next < buffered && buffer[next] != MAVLINK2_START_BYTE) next++
        skippedBytes += next - count
        buffer.copyInto(buffer, destinationOffset = 0, startIndex = next, endIndex = buffered)
        buffered -= next
    }

    private fun unsigned(index: Int): Int = buffer[index].toInt() and BYTE_MASK

    private companion object {
        const val BYTE_MASK = 0xFF
    }
}

private fun <T : Any> MutableList<T>?.plusKept(kept: T?): MutableList<T>? =
    if (kept == null) this else (this ?: mutableListOf()).apply { add(kept) }
