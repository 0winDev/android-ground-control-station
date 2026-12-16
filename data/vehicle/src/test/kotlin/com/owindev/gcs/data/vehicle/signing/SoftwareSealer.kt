package com.owindev.gcs.data.vehicle.signing

import java.security.GeneralSecurityException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [KeystoreSealer]'s AES-GCM with the key in memory, and a Keystore that fails while [failure] is set. */
internal class SoftwareSealer : Sealer {

    var failure: Exception? = null

    private var key: SecretKey? = null

    override fun exists(): Boolean = answering { key != null }

    override fun seal(plain: ByteArray): ByteArray = answering {
        val sealingKey = key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, sealingKey) }
        cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray = answering {
        if (sealed.size <= 12) throw AEADBadTagException()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key ?: throw GeneralSecurityException(), GCMParameterSpec(128, sealed, 0, 12))
        cipher.doFinal(sealed, 12, sealed.size - 12)
    }

    override fun delete() = answering { key = null }

    private fun <T> answering(action: () -> T): T {
        failure?.let { throw it }
        return action()
    }
}
