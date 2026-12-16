package com.owindev.gcs.data.vehicle.signing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and authenticates bytes with a key of its own. Slow: never on the main thread nor per frame. Everything may
 * throw [java.security.GeneralSecurityException] or [java.security.ProviderException].
 */
internal interface Sealer {

    fun exists(): Boolean

    /** [plain] encrypted, with the sealing key made first if there is none. */
    fun seal(plain: ByteArray): ByteArray

    /** What [seal] was given. Bytes changed since, or sealed with another key, throw. */
    fun open(sealed: ByteArray): ByteArray

    /** Deletes the sealing key, if there is one: what it sealed can never be opened again. */
    fun delete()
}

/**
 * AES-256-GCM under a key that never leaves Android Keystore
 * (https://developer.android.com/privacy-and-security/keystore). Sealed bytes are the 12-byte IV, which Keystore picks
 * at random each time, then the ciphertext with its 16-byte tag.
 *
 * The key asks for no user authentication: the link is signed with the screen locked too (REQ-046).
 */
internal class KeystoreSealer(private val alias: String) : Sealer {

    private val keyStore: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    // Not containsAlias: it also says false when Keystore fails, where getKey throws from API 31 on.
    override fun exists(): Boolean = answering { key() != null }

    override fun seal(plain: ByteArray): ByteArray = answering {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        val ciphertext = cipher.doFinal(plain)
        cipher.iv + ciphertext
    }

    override fun open(sealed: ByteArray): ByteArray = answering {
        if (sealed.size <= IV_LENGTH) throw AEADBadTagException("Too short to hold an IV")
        val key = key() ?: throw UnrecoverableKeyException("The sealing key is gone")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_LENGTH))
        cipher.doFinal(sealed, IV_LENGTH, sealed.size - IV_LENGTH)
    }

    override fun delete() = answering { keyStore.deleteEntry(alias) }

    /** Makes whatever else a maker's Keystore throws a [ProviderException]: it must never close the app. */
    @Suppress("TooGenericExceptionCaught")
    private fun <T> answering(action: () -> T): T = try {
        action()
    } catch (error: RuntimeException) {
        throw ProviderException(error)
    }

    private fun key(): SecretKey? = keyStore.getKey(alias, null) as SecretKey?

    private fun newKey(): SecretKey {
        val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        val spec = KeyGenParameterSpec.Builder(alias, purposes)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val KEY_BITS = 256
        const val TAG_BITS = 128
        const val IV_LENGTH = 12
    }
}
