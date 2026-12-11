package com.owindev.gcs.feature.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.maplibre.spatialk.geojson.MultiLineString
import org.maplibre.spatialk.geojson.Position

@Tag("REQ-061")
class RouteEditMapTest {

    @Test
    fun `GIVEN home and no waypoint WHEN drawing the legs THEN there is no line`() {
        val legs = listOf(HOME)

        val result = MultiLineString(lineOf(legs)).coordinates

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN no home WHEN drawing the geofence THEN there is no line`() {
        val circle = emptyList<Position>()

        val result = MultiLineString(lineOf(circle)).coordinates

        result shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN home and a waypoint WHEN drawing the legs THEN one line joins them`() {
        val legs = listOf(HOME, WAYPOINT)

        val result = MultiLineString(lineOf(legs)).coordinates

        result shouldBeEqualTo listOf(listOf(HOME, WAYPOINT))
    }

    @Test
    fun `GIVEN a finger in the root's pixels WHEN placing it on the map THEN it is in dp from the map's corner`() {
        val finger = Offset(x = 450f, y = 900f)

        val result = onMap(fingerInRoot = finger, mapInRoot = Offset(x = 150f, y = 300f), density = 3f)

        result shouldBeEqualTo DpOffset(x = 100.dp, y = 200.dp)
    }

    private companion object {
        val HOME = Position(longitude = 149.1652374, latitude = -35.3632621)
        val WAYPOINT = Position(longitude = 149.1660000, latitude = -35.3620000)
    }
}
