package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.INCOMPAT_FLAGS_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAVLINK2_START_BYTE
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNATURE_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNED_FLAG

/**
 * Signs the frames [MavlinkEncoder] makes with one key and [linkId], as `mavlink_sign_packet` does
 * (https://mavlink.io/en/guide/message_signing.html, Frame Format). Not thread-safe: it reuses its buffers.
 *
 * @param key 32 bytes, not all zero, copied; any other key is a caller bug: [IllegalArgumentException].
 * @param linkId 0..255.
 */
class FrameSigner(key: ByteArray, private val linkId: Int) {

    private val signature = SignatureHash(key)

    init {
        require(linkId in UINT8_RANGE) { "Link ID $linkId is outside $UINT8_RANGE" }
    }

    /**
     * A signed copy of [frame]. [timestamp] is in units of 10 µs since 2015-01-01 GMT. The vehicle takes the frame only
     * if it is higher than the last one of the same system, component and link ID and, the first time it hears them,
     * at most a minute behind its own clock: the caller sees to both.
     *
     * A timestamp outside 48 bits, or bytes that are not one whole unsigned frame of a message in [MavlinkMessages],
     * are caller bugs: [IllegalArgumentException]. The checksum of [frame] is not checked, only replaced. SETUP_SIGNING
     * is not in the table, so it is never signed (ADR 0012).
     */
    fun sign(frame: ByteArray, timestamp: Long): ByteArray {
        require(timestamp in TIMESTAMP_RANGE) { "Timestamp $timestamp is outside $TIMESTAMP_RANGE" }
        require(isUnsignedFrame(frame)) { "Not exactly one unsigned MAVLink 2 frame: ${frame.size} bytes" }
        val messageId = messageIdOf(frame)
        val crcExtra = requireNotNull(MavlinkMessages.crcExtraFor(messageId)) { "No CRC_EXTRA for message $messageId" }
        val signed = frame.copyOf(frame.size + SIGNATURE_LENGTH)
        // Before the checksum, which covers the flag.
        signed[INCOMPAT_FLAGS_INDEX] = SIGNED_FLAG.toByte()
        writeChecksum(signed, frame.size - CHECKSUM_LENGTH, crcExtra)
        signed[frame.size] = linkId.toByte()
        for (index in 0 until TIMESTAMP_BYTES) {
            signed[frame.size + 1 + index] = (timestamp ushr index * Byte.SIZE_BITS).toByte()
        }
        signature.write(signed)
        return signed
    }

    private fun isUnsignedFrame(frame: ByteArray): Boolean = mavlinkFrameLength(frame, 0, frame.size) == frame.size &&
        frame[0] == MAVLINK2_START_BYTE &&
        frame[INCOMPAT_FLAGS_INDEX] == 0.toByte()

    private companion object {
        const val TIMESTAMP_BYTES = 6
        val TIMESTAMP_RANGE = 0L..0xFFFF_FFFF_FFFFL
        val UINT8_RANGE = 0..0xFF
    }
}
