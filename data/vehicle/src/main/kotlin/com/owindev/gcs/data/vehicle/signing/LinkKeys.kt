package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.core.domain.signing.SigningKeyState
import java.security.GeneralSecurityException

/**
 * The key that signs and verifies the link, and the one [waiting] for the vehicle to sign with it (ADR 0012). Shared as
 * they are: nobody changes their bytes.
 */
internal class LinkKeys(val active: ActiveKey, val waiting: ByteArray? = null) {

    val state: SigningKeyState = when (active) {
        ActiveKey.Loading -> SigningKeyState.LOADING
        ActiveKey.None -> if (waiting == null) SigningKeyState.NONE else SigningKeyState.WAITING
        is ActiveKey.Held -> if (waiting == null) SigningKeyState.ACTIVE else SigningKeyState.ACTIVE_NEW_WAITING
        ActiveKey.Lost -> if (waiting == null) SigningKeyState.UNREADABLE else SigningKeyState.UNREADABLE_NEW_WAITING
    }

    /** One byte for what each key is, then both keys, zeros for none: the length does not tell the state. */
    fun encoded(): ByteArray {
        val (kind, key) = when (active) {
            ActiveKey.Loading -> error("Keys not read yet are never stored")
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

    /** Not read from the disk yet: nothing is sent nor accepted. */
    data object Loading : ActiveKey

    data object None : ActiveKey

    /**
     * Equal by the key's bytes: read again, it is the same. Printed as a fixed text, since the default would show the
     * hash of the [key].
     */
    class Held(val key: ByteArray) : ActiveKey {

        override fun equals(other: Any?): Boolean = other is Held && key.contentEquals(other.key)

        override fun hashCode(): Int = key.contentHashCode()

        override fun toString(): String = "Held(hidden)"
    }

    /** There was one and it cannot be read: never [None], which would accept unsigned frames. */
    data object Lost : ActiveKey
}
