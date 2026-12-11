package com.owindev.gcs.feature.mission

import androidx.compose.ui.unit.dp
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

@Tag("REQ-061")
class MissionLayoutTest {

    @ParameterizedTest
    @CsvSource(
        "1280, 800, true",
        "640, 360, true",
        "600, 599, true",
        "360, 640, false",
        "800, 1280, false",
        "599, 360, false",
        "700, 700, false",
    )
    fun `GIVEN a screen WHEN laying out the editor THEN the map goes beside the panel only when wide and landscape`(
        width: Int,
        height: Int,
        expected: Boolean,
    ) {
        val size = width.dp to height.dp

        val result = mapBesidePanel(size.first, size.second)

        result shouldBeEqualTo expected
    }
}
