package com.owindev.gcs.feature.hud

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics

/** One line and no chip: the phone's status bar has no room for another (REQ-017). */
@Composable
internal fun CotOutputLine(line: CotLine?) {
    if (line == null) return
    val text = stringResource(id = line.text)
    if (line.level == null) {
        PlainLine(text = text)
    } else {
        LevelLine(
            text = text,
            level = line.level,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            slim = true,
        )
    }
}
