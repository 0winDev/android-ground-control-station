package com.owindev.gcs.feature.map

import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-060")
class WaypointMarkTest {

    @Test
    fun `GIVEN item 2 current WHEN marking the items THEN those before are completed and those after ahead`() {
        val progress = MapProgress(current = 2)

        val result = (0..2).map { markOf(it, progress) }

        result shouldBeEqualTo listOf(WaypointMark.COMPLETED, WaypointMark.CURRENT, WaypointMark.AHEAD)
    }

    @Test
    fun `GIVEN no progress WHEN marking an item THEN it is ahead`() {
        val progress: MapProgress? = null

        val result = markOf(0, progress)

        result shouldBeEqualTo WaypointMark.AHEAD
    }
}
