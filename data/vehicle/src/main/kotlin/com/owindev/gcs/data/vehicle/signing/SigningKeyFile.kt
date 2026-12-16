package com.owindev.gcs.data.vehicle.signing

import com.owindev.gcs.data.vehicle.file.replaceWith
import com.owindev.gcs.data.vehicle.file.syncFolder
import com.owindev.gcs.data.vehicle.file.temporary
import java.io.File
import java.nio.file.Files

/** The folder of the signing keys in the app's private files, out of backup and device transfer (S-4). */
internal const val SIGNING_FOLDER = "signing"

/**
 * Both keys of the link in one encrypted file in [directory], so that neither changes without the other. Besides the
 * [sealer]'s failures, everything may throw [java.io.IOException].
 */
internal class SigningKeyFile(private val directory: File, private val sealer: Sealer) {

    private val file = File(directory, FILE_NAME)

    /**
     * The keys stored. With no file there is no key, unless the sealing key is still there: then the file was lost, and
     * its keys with it. A file that cannot be opened throws, and so does a Keystore that does not answer.
     */
    fun read(): LinkKeys {
        if (Files.notExists(file.toPath())) return LinkKeys(if (sealer.exists()) ActiveKey.Lost else ActiveKey.None)
        val plain = sealer.open(file.readBytes())
        return LinkKeys.decode(plain).also { plain.fill(0) }
    }

    /** Opens what it sealed before it replaces the old keys: a Keystore gone wrong must not cost them. */
    fun write(keys: LinkKeys) {
        val plain = keys.encoded()
        val sealed = sealer.seal(plain)
        plain.fill(0)
        sealer.open(sealed).fill(0)
        Files.createDirectories(directory.toPath())
        file.replaceWith(sealed)
    }

    /**
     * The next [write] makes a new sealing key. Until then there is a file that cannot be opened, an empty one if there
     * was none: without either, the next [read] would find no key.
     */
    fun renewSealingKey() {
        if (Files.notExists(file.toPath())) {
            Files.createDirectories(directory.toPath())
            file.replaceWith(ByteArray(0))
        }
        sealer.delete()
    }

    /** The sealing key goes first: without it, a file left behind says nothing. */
    fun delete() {
        try {
            sealer.delete()
        } finally {
            Files.deleteIfExists(file.temporary.toPath())
            Files.deleteIfExists(file.toPath())
            directory.syncFolder()
        }
    }

    companion object {
        const val FILE_NAME = "keys"
    }
}
