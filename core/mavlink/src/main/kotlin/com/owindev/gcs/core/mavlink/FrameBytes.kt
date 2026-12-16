package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.MavlinkFraming.CHECKSUM_START
import com.owindev.gcs.core.mavlink.MavlinkFraming.MESSAGE_ID_INDEX

// What MavlinkEncoder, FrameSigner and TlogWriter do alike to the bytes of one MAVLink 2 frame.

/** The message ID is 3 bytes, little-endian. */
internal fun messageIdOf(frame: ByteArray): Int =
    frame.uint16(MESSAGE_ID_INDEX) or (frame.uint8(MESSAGE_ID_INDEX + 2) shl 2 * Byte.SIZE_BITS)

/** Writes at [checksumIndex], little-endian, the checksum of the bytes between the start marker and it. */
internal fun writeChecksum(frame: ByteArray, checksumIndex: Int, crcExtra: Int) {
    val checksum = MavlinkCrc.compute(frame, CHECKSUM_START, checksumIndex - CHECKSUM_START, crcExtra)
    frame[checksumIndex] = checksum.toByte()
    frame[checksumIndex + 1] = (checksum shr Byte.SIZE_BITS).toByte()
}
