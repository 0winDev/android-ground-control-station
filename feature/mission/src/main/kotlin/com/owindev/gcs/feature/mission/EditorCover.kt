package com.owindev.gcs.feature.mission

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether a dialog covers the editor, or did until a moment ago: a touch then is not meant for the route, such as the
 * second tap of a double tap that closed the dialog.
 */
internal class EditorCover(private val scope: CoroutineScope) {

    var covers = false
        private set

    private var uncovering: Job? = null

    fun cover() {
        uncovering?.cancel()
        covers = true
    }

    fun uncover() {
        uncovering?.cancel()
        uncovering = scope.launch {
            delay(DOUBLE_TAP_MILLIS)
            covers = false
        }
    }
}

/** Longer than the system's double tap, 300 ms. */
internal const val DOUBLE_TAP_MILLIS = 500L
