package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_START
import com.owindev.gcs.core.mavlink.MavlinkFraming.INCOMPAT_FLAGS_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAVLINK2_START_BYTE
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNATURE_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNED_FLAG

/**
 * Writes .tlog records as pymavlink's `mavutil.py` does: the timestamp with its two low bits (pymavlink's link ID)
 * cleared, then exactly one frame, since a whole datagram after one timestamp breaks readers (ADR 0006). A negative
 * timestamp or bytes that are not exactly one MAVLink 1 or 2 frame are a caller bug: [IllegalArgumentException].
 */
object TlogWriter {

    private const val LOW_BITS = 0x3L

    // common.xml. The codec does not decode it, so it is recognised by its ID alone.
    private const val SETUP_SIGNING_ID = 256

    /** The record for [frame] received or sent at [timestampMicros], µs since the Unix epoch. */
    fun record(timestampMicros: Long, frame: ByteArray): ByteArray {
        require(timestampMicros >= 0) { "A timestamp before the Unix epoch: $timestampMicros µs" }
        requireOneFrame(frame)
        val record = ByteArray(TIMESTAMP_LENGTH + frame.size)
        val stored = timestampMicros and LOW_BITS.inv()
        for (index in 0 until TIMESTAMP_LENGTH) {
            val shift = (TIMESTAMP_LENGTH - 1 - index) * Byte.SIZE_BITS
            record[index] = (stored shr shift).toByte()
        }
        frame.copyInto(record, destinationOffset = TIMESTAMP_LENGTH)
        return record
    }

    /**
     * [frame] as the signing guide's Logging rules (https://mavlink.io/en/guide/message_signing.html#logging) let it
     * into the log (ADR 0006): the same array if unsigned; if signed, a copy with the signed flag cleared, the
     * signature removed and the checksum recomputed with [crcExtraLookup]. SETUP_SIGNING, a signed frame whose message
     * ID has no CRC_EXTRA and MAVLink 1 are [LogFrame.LeftOut]. Bytes that are not exactly one frame:
     * [IllegalArgumentException].
     *
     * With [signatureVerified], only for a frame [SignatureVerifier] has verified, a CRC_EXTRA the lookup lacks is
     * worked out from the frame's own checksum: the signature covers it, so it is the sender's.
     */
    fun loggable(frame: ByteArray, crcExtraLookup: CrcExtraLookup, signatureVerified: Boolean = false): LogFrame {
        requireOneFrame(frame)
        if (frame[0] != MAVLINK2_START_BYTE) return LogFrame.Mavlink1
        val messageId = messageIdOf(frame)
        val incompatFlags = frame.uint8(INCOMPAT_FLAGS_INDEX)
        return when {
            messageId == SETUP_SIGNING_ID -> LogFrame.SetupSigning

            incompatFlags and SIGNED_FLAG == 0 -> LogFrame.Write(frame)

            else -> (crcExtraLookup.crcExtraFor(messageId) ?: if (signatureVerified) crcExtraOf(frame) else null)
                ?.let { LogFrame.Write(withoutSignature(frame, incompatFlags, it)) }
                ?: LogFrame.SignedUnknownMessage
        }
    }

    private fun withoutSignature(signed: ByteArray, incompatFlags: Int, crcExtra: Int): ByteArray {
        val frame = signed.copyOf(signed.size - SIGNATURE_LENGTH)
        frame[INCOMPAT_FLAGS_INDEX] = (incompatFlags and SIGNED_FLAG.inv()).toByte()
        writeChecksum(frame, frame.size - CHECKSUM_LENGTH, crcExtra)
        return frame
    }

    private fun crcExtraOf(signed: ByteArray): Int? {
        val checksumIndex = signed.size - SIGNATURE_LENGTH - CHECKSUM_LENGTH
        return MavlinkCrc.crcExtraOf(
            signed,
            CHECKSUM_START,
            checksumIndex - CHECKSUM_START,
            checksum = signed.uint16(checksumIndex),
        )
    }

    private fun requireOneFrame(frame: ByteArray) {
        require(mavlinkFrameLength(frame, 0, frame.size) == frame.size) {
            "Not exactly one MAVLink frame: ${frame.size} bytes"
        }
    }
}
