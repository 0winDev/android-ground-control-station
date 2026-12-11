package com.owindev.gcs.feature.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import com.owindev.gcs.core.designsystem.theme.GcsTheme
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.maplibre.compose.map.MapState
import org.maplibre.compose.map.StyleLoadState
import org.maplibre.compose.style.BaseStyle

/**
 * How a map starts in the theme's palette: on the fallback, which needs no network, so the map's own layers and
 * overlays show at once, then on the remote style once the map has presented one. A remote style not loaded within
 * [STYLE_TIMEOUT] is dropped for the fallback until the palette changes: a network that answers nothing (a telemetry
 * Wi-Fi without internet) never fails the load, and trying again would drop the map's layers each time.
 */
internal class MapStyleStart(
    private val remote: BaseStyle?,
    private val fallback: BaseStyle,
    private val presented: MutableState<Boolean>,
    private val failed: MutableState<BaseStyle?>,
) {

    /** The style to draw now. */
    val style: BaseStyle get() = styleToDraw(remote, presented.value, failed.value, fallback)

    /** Moves to the remote style once [mapState] presented one, and back to the fallback if it does not load. */
    @Composable
    fun Follow(mapState: MapState) {
        LaunchedEffect(mapState) {
            mapState.awaitViewport()
            presented.value = true
        }
        val drawn = style
        LaunchedEffect(mapState, remote, drawn == remote) {
            if (remote == null || drawn != remote) return@LaunchedEffect
            val settled = snapshotFlow { mapState.style.loadState.settled() }
            if (!styleLoadedWithin(STYLE_TIMEOUT, settled)) failed.value = remote
        }
    }
}

/** The start of a map in the theme's palette; the palette is read here, never copied, so a change redraws it. */
@Composable
internal fun rememberMapStyleStart(): MapStyleStart {
    val context = LocalContext.current
    val nightStyle by produceState<String?>(initialValue = null) {
        value = withContext(Dispatchers.IO) {
            context.assets.open(NIGHT_STYLE_ASSET).bufferedReader().use { it.readText() }
        }
    }
    val presented = remember { mutableStateOf(false) }
    val failed = remember { mutableStateOf<BaseStyle?>(null) }
    return MapStyleStart(
        remote = nightStyle?.let { remoteStyleOf(GcsTheme.palette, it) },
        fallback = fallbackStyleOf(MaterialTheme.colorScheme.background),
        presented = presented,
        failed = failed,
    )
}

/** The remote style once the map has [presented] one and unless it [failed]; the [fallback] otherwise. */
internal fun styleToDraw(remote: BaseStyle?, presented: Boolean, failed: BaseStyle?, fallback: BaseStyle): BaseStyle =
    remote?.takeIf { presented && it != failed } ?: fallback

/** Whether a style loaded within [timeout]: [settled] is `true` once loaded, `false` once failed, `null` before. */
internal suspend fun styleLoadedWithin(timeout: Duration, settled: Flow<Boolean?>): Boolean =
    withTimeoutOrNull(timeout) { settled.filterNotNull().first() } ?: false

private fun StyleLoadState.settled(): Boolean? = when (this) {
    StyleLoadState.Ready -> true
    is StyleLoadState.Failed -> false
    else -> null
}

/** The whole world, until the camera is moved to something. */
internal const val WORLD_ZOOM = 1.0

internal val STYLE_TIMEOUT = 10.seconds
