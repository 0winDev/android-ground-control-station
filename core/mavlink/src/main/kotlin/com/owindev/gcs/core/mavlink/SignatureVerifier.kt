package com.owindev.gcs.core.mavlink

import com.owindev.gcs.core.mavlink.MavlinkFraming.COMPONENT_ID_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.INCOMPAT_FLAGS_INDEX
import com.owindev.gcs.core.mavlink.MavlinkFraming.MAVLINK2_START_BYTE
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNATURE_LENGTH
import com.owindev.gcs.core.mavlink.MavlinkFraming.SIGNED_FLAG
import com.owindev.gcs.core.mavlink.MavlinkFraming.SYSTEM_ID_INDEX
import com.owindev.gcs.core.mavlink.SignatureResult.BAD_SIGNATURE
import com.owindev.gcs.core.mavlink.SignatureResult.REPLAYED
import com.owindev.gcs.core.mavlink.SignatureResult.TOO_MANY_STREAMS
import com.owindev.gcs.core.mavlink.SignatureResult.TOO_OLD
import com.owindev.gcs.core.mavlink.SignatureResult.UNSIGNED
import com.owindev.gcs.core.mavlink.SignatureResult.VERIFIED
import java.security.MessageDigest

/**
 * Verifies MAVLink 2 signatures made with one key, then their timestamps, as `mavlink_signature_check` does
 * (https://mavlink.io/en/guide/message_signing.html and
 * https://github.com/mavlink/c_library_v2/blob/master/mavlink_helpers.h). Only a [VERIFIED] frame changes what it
 * remembers. Keep one per key for as long as the key is used, across sockets and sessions: a new one has forgotten what
 * it heard and takes recent frames again. Used from one coroutine: not thread-safe.
 *
 * Timestamps are in units of 10 µs since 2015-01-01 GMT.
 *
 * @param key 32 bytes, copied; any other length is a caller bug: [IllegalArgumentException].
 */
class SignatureVerifier(key: ByteArray) {

    private val key = key.copyOf()
    private val sha256 = MessageDigest.getInstance("SHA-256")
    private val hash = ByteArray(HASH_LENGTH)
    private val streams = IntArray(MAX_STREAMS)
    private val lastTimestamps = LongArray(MAX_STREAMS)
    private var streamCount = 0

    /** The highest timestamp of a [VERIFIED] frame, or 0 before the first one. */
    var highestTimestamp = 0L
        private set

    init {
        require(key.size == KEY_LENGTH) { "A signing key has $KEY_LENGTH bytes, not ${key.size}" }
    }

    /**
     * Checks [frame]'s exact bytes, whatever its message ID, at this GCS's own signing time [gcsTimestamp]. Never
     * throws: bytes that are not one whole signed MAVLink 2 frame are [UNSIGNED].
     */
    fun verify(frame: RawFrame, gcsTimestamp: Long): SignatureResult = when {
        !isSigned(frame.bytes) -> UNSIGNED
        !signatureMatches(frame.bytes) -> BAD_SIGNATURE
        else -> checkTimestamp(streamOf(frame.bytes), timestampOf(frame.bytes), gcsTimestamp)
    }

    // The guide rejects a timestamp that is "smaller". The reference code rejects an equal one too, or a copy of a
    // frame would pass.
    private fun checkTimestamp(stream: Int, timestamp: Long, gcsTimestamp: Long): SignatureResult {
        val index = indexOf(stream)
        return when {
            index < streamCount && timestamp <= lastTimestamps[index] -> REPLAYED

            index == MAX_STREAMS -> TOO_MANY_STREAMS

            index == streamCount && timestamp < maxOf(gcsTimestamp, highestTimestamp) - MAX_AGE -> TOO_OLD

            else -> {
                remember(index, stream, timestamp)
                VERIFIED
            }
        }
    }

    private fun isSigned(bytes: ByteArray): Boolean = mavlinkFrameLength(bytes, 0, bytes.size) == bytes.size &&
        bytes[0] == MAVLINK2_START_BYTE &&
        bytes[INCOMPAT_FLAGS_INDEX].toInt() and SIGNED_FLAG != 0

    /**
     * The signature is the first 6 bytes of SHA-256 over the key and the frame up to the signature: unlike the
     * checksum, with its start marker. Every byte is compared, so the time taken says nothing about where they differ.
     */
    private fun signatureMatches(bytes: ByteArray): Boolean {
        val signatureStart = bytes.size - HASH_PREFIX_LENGTH
        sha256.update(key)
        sha256.update(bytes, 0, signatureStart)
        sha256.digest(hash, 0, HASH_LENGTH)
        var difference = 0
        for (index in 0 until HASH_PREFIX_LENGTH) {
            difference = difference or (hash[index].toInt() xor bytes[signatureStart + index].toInt())
        }
        return difference == 0
    }

    /** System, component and link ID packed in one [Int], so that looking a stream up allocates nothing. */
    private fun streamOf(bytes: ByteArray): Int = bytes.uint8(SYSTEM_ID_INDEX) or
        (bytes.uint8(COMPONENT_ID_INDEX) shl Byte.SIZE_BITS) or
        (bytes.uint8(bytes.size - SIGNATURE_LENGTH) shl 2 * Byte.SIZE_BITS)

    /** The 48 bits after the link ID, little-endian. */
    private fun timestampOf(bytes: ByteArray): Long {
        val start = bytes.size - SIGNATURE_LENGTH + 1
        return bytes.uint32(start) or (bytes.uint16(start + Int.SIZE_BYTES).toLong() shl Int.SIZE_BITS)
    }

    /** Where [stream] is, or [streamCount] if it is new. */
    private fun indexOf(stream: Int): Int {
        var index = 0
        while (index < streamCount && streams[index] != stream) index++
        return index
    }

    private fun remember(index: Int, stream: Int, timestamp: Long) {
        if (index == streamCount) streamCount++
        streams[index] = stream
        lastTimestamps[index] = timestamp
        highestTimestamp = maxOf(highestTimestamp, timestamp)
    }

    private companion object {
        const val KEY_LENGTH = 32
        const val HASH_LENGTH = 32
        const val HASH_PREFIX_LENGTH = 6

        // MAVLINK_MAX_SIGNING_STREAMS in the reference mavlink_types.h.
        const val MAX_STREAMS = 16

        // "not more than 6 million (one minute) behind the current timestamp" (message_signing.html, Timestamp
        // Handling).
        const val MAX_AGE = 6_000_000L
    }
}
