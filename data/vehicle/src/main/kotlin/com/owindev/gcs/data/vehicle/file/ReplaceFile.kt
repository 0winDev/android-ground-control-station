package com.owindev.gcs.data.vehicle.file

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** Puts [bytes] in this file, on the disk before it returns; a crash leaves the old ones or these, never a torn file. */
internal fun File.replaceWith(bytes: ByteArray) {
    FileOutputStream(temporary).use { output ->
        output.write(bytes)
        output.fd.sync()
    }
    Files.move(temporary.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE)
    parentFile?.syncFolder()
}

/** Where [replaceWith] writes first: a crash can leave it behind, whole. */
internal val File.temporary: File get() = File(parentFile, "$name.tmp")

/**
 * Puts this folder's file names on the disk, or a power cut can bring a replaced file back. `false` if it cannot, as on
 * Windows, where the unit tests run; what was replaced stays replaced.
 */
internal fun File.syncFolder(): Boolean = try {
    FileChannel.open(toPath(), StandardOpenOption.READ).use { it.force(true) }
    true
} catch (_: IOException) {
    false
}
