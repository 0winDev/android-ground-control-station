package com.owindev.gcs.feature.signing

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/**
 * Puts the key's text on the clipboard only when the operator asks, marked sensitive so the keyboard and the system's
 * preview do not show it (REQ-065), and empties it only while it still holds that copy.
 */
class KeyClipboard @Inject constructor(@ApplicationContext context: Context) {

    private val manager = context.getSystemService(ClipboardManager::class.java)

    /** When the copy reached the clipboard, or `null` if this app cannot read it back. */
    fun copy(text: String): Long? {
        val clip = ClipData.newPlainText(LABEL, text)
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
        manager.setPrimaryClip(clip)
        return manager.primaryClipDescription?.timestamp
    }

    /** Reads the description only: reading the clip itself would show a paste notice, and need the text compared. */
    fun emptyIfStill(copiedAt: Long) {
        val now = manager.primaryClipDescription ?: return
        if (!holdsCopy(now.label, now.timestamp, copiedAt)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            manager.clearPrimaryClip()
        } else {
            manager.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }

    internal companion object {
        const val LABEL = "GCS signing key"

        /** `ClipDescription.EXTRA_IS_SENSITIVE`, a constant only from API 33: the docs give its value for older ones. */
        private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }
}

/** Whether the clipboard still holds this app's copy: its label, and the time it reached the clipboard. */
internal fun holdsCopy(label: CharSequence?, timestamp: Long, copiedAt: Long): Boolean =
    label?.toString() == KeyClipboard.LABEL && timestamp == copiedAt
