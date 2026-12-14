package com.owindev.gcs.feature.mission

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Holds back what a touch does for a moment after the button under it changed: it was meant for the one before. */
internal class TouchHold(private val scope: CoroutineScope) {

    var holds = false
        private set

    private var ending: Job? = null
    private var shown = false

    /** Starts when the button comes into sight. */
    fun onShown(now: Boolean) {
        if (now && !shown) start()
        shown = now
    }

    fun start() {
        ending?.cancel()
        holds = true
        ending = scope.launch {
            delay(DOUBLE_TAP_MILLIS)
            holds = false
        }
    }
}
