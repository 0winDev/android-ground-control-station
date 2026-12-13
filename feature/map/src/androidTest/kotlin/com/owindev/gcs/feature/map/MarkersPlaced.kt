package com.owindev.gcs.feature.map

import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.ComposeContentTestRule

private const val MAP_TIMEOUT_MS = 15_000L
private const val STILL_MS = 300L

/** The map places its markers in real time, not the test's clock: until then they sit in its corner or move. */
internal fun ComposeContentTestRule.awaitMarkersPlaced(vararg descriptions: String) {
    var corners = emptyList<Offset>()
    var stillSince = SystemClock.uptimeMillis()
    waitUntil(
        conditionDescription = "${descriptions.toList()} placed by the map: out of its corner, still for $STILL_MS ms",
        timeoutMillis = MAP_TIMEOUT_MS,
    ) {
        val now = descriptions
            .flatMap { onAllNodes(hasContentDescription(it)).fetchSemanticsNodes() }
            .map { it.positionInRoot }
        if (now != corners) {
            corners = now
            stillSince = SystemClock.uptimeMillis()
        }
        val placed = now.size == descriptions.size && Offset.Zero !in now
        placed && SystemClock.uptimeMillis() - stillSince >= STILL_MS
    }
}
