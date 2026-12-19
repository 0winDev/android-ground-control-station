package com.owindev.gcs.navigation

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/**
 * Keeps the window out of screenshots, screen recordings and the recent apps view while [content] is shown (REQ-065,
 * `docs/security.md` P-3). The flag belongs to the whole window, so it is cleared on leaving, or the flight screen
 * could not be captured either.
 */
@Composable
internal fun SecureWindow(content: @Composable () -> Unit) {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    content()
}
