package com.owindev.gcs.data.vehicle.signing

import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [KeystoreSealer]'s AES-GCM with the key in memory, and a Keystore that fails while [failure] is set, or the next
 * [failures] times, or with a [broken] key until it is deleted.
 */
internal class SoftwareSealer : Sealer {

    var failure: Exception? = null

    var failures = 0

    var broken = false

    /** It makes no more keys. */
    var exhausted = false

    /** The last bit of what it seals is wrong. */
    var damaging = false

    private var key: SecretKey? = null

    override fun exists(): Boolean = answering { key != null }

    override fun seal(plain: ByteArray): ByteArray = answering {
        if (broken) throw GeneralSecurityException()
        val sealingKey = key ?: newKey().also { key = it }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, sealingKey) }
        val sealed = cipher.iv + cipher.doFinal(plain)
        if (damaging) sealed[sealed.lastIndex] = (sealed.last().toInt() xor 1).toByte()
        sealed
    }

    override fun open(sealed: ByteArray): ByteArray = answering {
        if (broken) throw GeneralSecurityException()
        if (sealed.size <= 12) throw AEADBadTagException()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key ?: throw GeneralSecurityException(), GCMParameterSpec(128, sealed, 0, 12))
        cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    override fun delete() = answering {
        key = null
        broken = false
    }

    private fun newKey(): SecretKey {
        if (exhausted) throw ProviderException()
        return KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    private fun <T> answering(action: () -> T): T {
        failure?.let { throw it }
        if (failures-- > 0) throw ProviderException()
        failures = 0
        return action()
    }
}
