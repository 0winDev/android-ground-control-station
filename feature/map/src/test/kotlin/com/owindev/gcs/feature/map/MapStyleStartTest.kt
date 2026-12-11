package com.owindev.gcs.feature.map

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.maplibre.compose.style.BaseStyle

@Tag("REQ-034")
class MapStyleStartTest {

    @Test
    fun `GIVEN no style presented yet WHEN choosing the style THEN the map draws the fallback, needing no network`() {
        val presented = false

        val result = styleToDraw(REMOTE, presented, failed = null, fallback = FALLBACK)

        result shouldBeEqualTo FALLBACK
    }

    @Test
    fun `GIVEN the night style not read yet WHEN choosing the style THEN the map draws the fallback`() {
        val remote = null

        val result = styleToDraw(remote, presented = true, failed = null, fallback = FALLBACK)

        result shouldBeEqualTo FALLBACK
    }

    @Test
    fun `GIVEN a style presented WHEN choosing the style THEN the map draws OpenFreeMap's`() {
        val presented = true

        val result = styleToDraw(REMOTE, presented, failed = null, fallback = FALLBACK)

        result shouldBeEqualTo REMOTE
    }

    @Test
    fun `GIVEN the remote style failed WHEN choosing the style THEN the map goes back to the fallback`() {
        val failed = REMOTE

        val result = styleToDraw(REMOTE, presented = true, failed = failed, fallback = FALLBACK)

        result shouldBeEqualTo FALLBACK
    }

    @Test
    fun `GIVEN another palette's style failed WHEN choosing the style THEN the map draws the remote one`() {
        val failed = BaseStyle.Uri("https://tiles.openfreemap.org/styles/liberty")

        val result = styleToDraw(REMOTE, presented = true, failed = failed, fallback = FALLBACK)

        result shouldBeEqualTo REMOTE
    }

    @Test
    fun `GIVEN a style loading WHEN it loads just before 10 s THEN it counts as loaded`() = runTest {
        val settled = MutableStateFlow<Boolean?>(null)
        val deferred = async(start = CoroutineStart.UNDISPATCHED) { styleLoadedWithin(STYLE_TIMEOUT, settled) }

        testScheduler.advanceTimeBy(9.999.seconds)
        settled.value = true
        val result = deferred.await()

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN a network that answers nothing WHEN 10 s pass THEN the style counts as not loaded`() = runTest {
        val settled = MutableStateFlow<Boolean?>(null)
        val started = testScheduler.timeSource.markNow()

        val deferred = async(start = CoroutineStart.UNDISPATCHED) { styleLoadedWithin(STYLE_TIMEOUT, settled) }
        val result = deferred.await()

        result shouldBeEqualTo false
        started.elapsedNow() shouldBeEqualTo 10.seconds
    }

    @Test
    fun `GIVEN a style loading WHEN it fails THEN it counts as not loaded at once`() = runTest {
        val settled = MutableStateFlow<Boolean?>(null)
        val started = testScheduler.timeSource.markNow()
        val deferred = async(start = CoroutineStart.UNDISPATCHED) { styleLoadedWithin(STYLE_TIMEOUT, settled) }

        settled.value = false
        val result = deferred.await()

        result shouldBeEqualTo false
        started.elapsedNow() shouldBeEqualTo 0.seconds
    }

    private companion object {
        val REMOTE = BaseStyle.Json("""{"version":8,"sources":{},"layers":[]}""")
        val FALLBACK = BaseStyle.Json("""{"version":8,"sources":{},"layers":[{"id":"background"}]}""")
    }
}
