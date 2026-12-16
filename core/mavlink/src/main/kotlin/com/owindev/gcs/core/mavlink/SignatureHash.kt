package com.owindev.gcs.core.mavlink

import java.security.MessageDigest

/**
 * The signature of a frame with one key: the first 6 bytes of SHA-256 over the key and the frame up to its last 6
 * bytes, unlike the checksum with its start marker (https://mavlink.io/en/guide/message_signing.html, Signature).
 * Shared by [SignatureVerifier] and [FrameSigner]. Not thread-safe: it reuses its buffers.
 */
internal class SignatureHash(key: ByteArray) {

    private val key = key.copyOf()
    private val sha256 = MessageDigest.getInstance("SHA-256")
    private val hash = ByteArray(HASH_LENGTH)

    init {
        require(key.size == KEY_LENGTH) { "A signing key has $KEY_LENGTH bytes, not ${key.size}" }
        // ArduPilot's "no key": anyone could sign with it (ADR 0012).
        require(key.any { it != 0.toByte() }) { "A signing key cannot be all zeros" }
    }

    /** Every byte is compared, so the time taken says nothing about where they differ. */
    fun matches(signed: ByteArray): Boolean {
        val start = compute(signed)
        var difference = 0
        for (index in 0 until PREFIX_LENGTH) {
            difference = difference or (hash[index].toInt() xor signed[start + index].toInt())
        }
        return difference == 0
    }

    /** Writes the last 6 bytes of [signed] from all the ones before them. */
    fun write(signed: ByteArray) {
        hash.copyInto(signed, destinationOffset = compute(signed), startIndex = 0, endIndex = PREFIX_LENGTH)
    }

    /** Leaves the hash in [hash] and returns where the signature goes. */
    private fun compute(signed: ByteArray): Int {
        val start = signed.size - PREFIX_LENGTH
        sha256.update(key)
        sha256.update(signed, 0, start)
        sha256.digest(hash, 0, HASH_LENGTH)
        return start
    }

    private companion object {
        const val KEY_LENGTH = 32
        const val HASH_LENGTH = 32
        const val PREFIX_LENGTH = 6
    }
}
