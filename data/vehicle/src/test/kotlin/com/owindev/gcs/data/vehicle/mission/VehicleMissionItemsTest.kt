package com.owindev.gcs.data.vehicle.mission

import com.owindev.gcs.core.domain.route.RouteItem.Land
import com.owindev.gcs.core.domain.route.RouteItem.ReturnToLaunch
import com.owindev.gcs.core.domain.route.RouteItem.TakeOff
import com.owindev.gcs.core.domain.route.RouteItem.Waypoint
import com.owindev.gcs.core.domain.route.readback.VehicleItem
import com.owindev.gcs.core.mavlink.MavlinkDecoder
import com.owindev.gcs.core.mavlink.MavlinkMessage.MissionItemInt
import com.owindev.gcs.core.mavlink.MavlinkMessages
import com.owindev.gcs.core.mavlink.MavlinkParser
import com.owindev.gcs.core.testing.readFixture
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-058")
class VehicleMissionItemsTest {

    private lateinit var itemOf: (MissionItemInt) -> VehicleItem

    @BeforeEach
    fun setUp() {
        itemOf = ::vehicleItemOf
    }

    @Test
    fun `GIVEN items as ArduCopter gave them back WHEN mapping them THEN only those a route can hold are known`() {
        val items = MavlinkParser(MavlinkMessages)
            .parse(readFixture("mission/read-back-items.bin"))
            .map { MavlinkDecoder.decode(it) as MissionItemInt }

        val result = items.map(itemOf)

        result shouldBeEqualTo listOf(
            VehicleItem.Known(TakeOff(altitudeMetres = 10.0)),
            VehicleItem.Known(ReturnToLaunch),
            VehicleItem.Known(Land),
            VehicleItem.Other,
            VehicleItem.Other,
            VehicleItem.Other,
            VehicleItem.Other,
            VehicleItem.Other,
        )
    }

    @Test
    fun `GIVEN a waypoint WHEN mapping it THEN position, altitude and hold are its own`() {
        val item = WAYPOINT.copy(param1 = 5f, z = 33.5f)

        val result = itemOf(item)

        result shouldBeEqualTo VehicleItem.Known(Waypoint(-35.3623715, 149.1639215, 33.5, 5.0))
    }

    @ParameterizedTest
    @CsvSource("1, 0", "0, 1")
    fun `GIVEN a land with only one coordinate WHEN mapping it THEN no route can hold it`(x: Int, y: Int) {
        val item = WAYPOINT.copy(command = 21, x = x, y = y)

        val result = itemOf(item)

        result shouldBeEqualTo VehicleItem.Other
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 10])
    fun `GIVEN a land without position in an absolute or terrain frame WHEN mapping it THEN no route can hold it`(
        frame: Int,
    ) {
        val item = WAYPOINT.copy(command = 21, frame = frame, x = 0, y = 0)

        val result = itemOf(item)

        result shouldBeEqualTo VehicleItem.Other
    }

    @ParameterizedTest
    @ValueSource(floats = [Float.NaN, Float.POSITIVE_INFINITY])
    fun `GIVEN an altitude not finite WHEN mapping a waypoint and a take off THEN no route can hold them`(z: Float) {
        val items = listOf(WAYPOINT.copy(z = z), WAYPOINT.copy(command = 22, z = z))

        val result = items.map(itemOf)

        result shouldBeEqualTo listOf(VehicleItem.Other, VehicleItem.Other)
    }

    @ParameterizedTest
    @ValueSource(floats = [Float.NaN, Float.POSITIVE_INFINITY])
    fun `GIVEN a hold not finite WHEN mapping a waypoint THEN no route can hold it`(hold: Float) {
        val item = WAYPOINT.copy(param1 = hold)

        val result = itemOf(item)

        result shouldBeEqualTo VehicleItem.Other
    }

    private companion object {
        val WAYPOINT = MissionItemInt(
            targetSystem = 255,
            targetComponent = 190,
            seq = 1,
            frame = 3,
            command = 16,
            current = 0,
            autocontinue = 1,
            param1 = 0f,
            param2 = 0f,
            param3 = 0f,
            param4 = 0f,
            x = -353_623_715,
            y = 1_491_639_215,
            z = 10f,
            missionType = 0,
        )
    }
}
