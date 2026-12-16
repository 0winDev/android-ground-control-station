package com.owindev.gcs.data.vehicle.signing

import java.security.GeneralSecurityException

/** The key that signs and verifies the link, and the one [waiting] for the vehicle to sign with it (ADR 0012). */
internal class LinkKeys(val active: ActiveKey, val waiting: ByteArray? = null) {

    /** One byte for what each key is, then both keys, zeros for none: the length does not tell the state. */
    fun encoded(): ByteArray {
        val (kind, key) = when (active) {
            ActiveKey.None -> NONE to NO_KEY
            is ActiveKey.Held -> HELD to active.key
            ActiveKey.Lost -> LOST to NO_KEY
        }
        val bytes = byteArrayOf(kind, if (waiting == null) NONE else HELD) + key + (waiting ?: NO_KEY)
        check(bytes.size == ENCODED_LENGTH) { "A signing key has $KEY_LENGTH bytes" }
        return bytes
    }

    companion object {
        private const val KEY_LENGTH = 32
        private const val KINDS_LENGTH = 2
        private const val ENCODED_LENGTH = KINDS_LENGTH + 2 * KEY_LENGTH
        private const val NONE: Byte = 0
        private const val HELD: Byte = 1
        private const val LOST: Byte = 2
        private val NO_KEY = ByteArray(KEY_LENGTH)

        /** What [encoded] gave; anything else throws [GeneralSecurityException], as bytes that cannot be opened do. */
        fun decode(bytes: ByteArray): LinkKeys {
            val known = bytes.size == ENCODED_LENGTH && bytes[0] in NONE..LOST && bytes[1] in NONE..HELD
            if (!known) throw GeneralSecurityException("Not the signing keys' format")
            val (first, second) = List(2) { index ->
                val start = KINDS_LENGTH + index * KEY_LENGTH
                bytes.copyOfRange(start, start + KEY_LENGTH)
            }
            val active = when (bytes[0]) {
                NONE -> ActiveKey.None
                HELD -> ActiveKey.Held(first)
                else -> ActiveKey.Lost
            }
            return LinkKeys(active, waiting = second.takeIf { bytes[1] == HELD })
        }
    }
}

internal sealed interface ActiveKey {

    data object None : ActiveKey

    /** Not a data class: its `toString` never shows the [key]. */
    class Held(val key: ByteArray) : ActiveKey

    /** There was one and it cannot be read: never [None], which would accept unsigned frames. */
    data object Lost : ActiveKey
}
