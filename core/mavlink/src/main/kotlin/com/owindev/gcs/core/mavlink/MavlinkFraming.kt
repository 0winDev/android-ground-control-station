package com.owindev.gcs.core.mavlink

/**
 * The layout of a MAVLink frame on the wire, shared by the parser, the encoder and the .tlog reader and writer:
 * https://mavlink.io/en/guide/serialization.html ("MAVLink 2 Packet Format" and "MAVLink 1 Packet Format").
 */
internal object MavlinkFraming {

    const val MAVLINK2_START = 0xFD
    const val MAVLINK2_START_BYTE = MAVLINK2_START.toByte()
    const val MAVLINK2_HEADER_LENGTH = 10

    // MAVLink 1 is only delimited by the .tlog reader, never parsed (ADR 0006).
    const val MAVLINK1_START = 0xFE
    const val MAVLINK1_HEADER_LENGTH = 6

    const val MAX_PAYLOAD_LENGTH = 255
    const val CHECKSUM_LENGTH = 2

    // Link ID, timestamp and signature: https://mavlink.io/en/guide/message_signing.html (Frame Format)
    const val SIGNATURE_LENGTH = 13
    const val MAX_FRAME_LENGTH = MAVLINK2_HEADER_LENGTH + MAX_PAYLOAD_LENGTH + CHECKSUM_LENGTH + SIGNATURE_LENGTH

    // LEN is at the same index in both versions; the rest are MAVLink 2 only.
    const val LEN_INDEX = 1
    const val INCOMPAT_FLAGS_INDEX = 2
    const val COMPAT_FLAGS_INDEX = 3
    const val SEQUENCE_INDEX = 4
    const val SYSTEM_ID_INDEX = 5
    const val COMPONENT_ID_INDEX = 6
    const val MESSAGE_ID_INDEX = 7

    // The checksum covers the header after the start marker, then the payload.
    const val CHECKSUM_START = 1

    // MAVLINK_IFLAG_SIGNED, the only incompatibility flag this codec supports.
    const val SIGNED_FLAG = 0x01
}
