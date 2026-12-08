package com.owindev.gcs.core.domain.route.readback

import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.RouteItem.Land
import com.owindev.gcs.core.domain.route.RouteItem.ReturnToLaunch
import com.owindev.gcs.core.domain.route.RouteItem.TakeOff
import com.owindev.gcs.core.domain.route.RouteItem.Waypoint
import com.owindev.gcs.core.domain.route.readback.MissionComparison.Differs
import com.owindev.gcs.core.domain.route.readback.MissionComparison.Matches
import com.owindev.gcs.core.domain.route.readback.MissionDifference.Altitude
import com.owindev.gcs.core.domain.route.readback.MissionDifference.EmptyRoute
import com.owindev.gcs.core.domain.route.readback.MissionDifference.Hold
import com.owindev.gcs.core.domain.route.readback.MissionDifference.ItemCount
import com.owindev.gcs.core.domain.route.readback.MissionDifference.Kind
import com.owindev.gcs.core.domain.route.readback.MissionDifference.Position
import com.owindev.gcs.core.domain.vehicle.SystemId
import com.owindev.gcs.core.domain.vehicle.command.CommandKey
import com.owindev.gcs.core.testing.readFixture
import kotlin.time.TestTimeSource
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-058")
class MissionComparatorTest {

    private lateinit var comparator: MissionComparator

    @BeforeEach
    fun setUp() {
        comparator = MissionComparator()
    }

    @ParameterizedTest
    @MethodSource("storedItems")
    fun `GIVEN an item as ArduCopter gave it back WHEN comparing it with the one sent THEN matches`(stored: Stored) {
        val sent = WAYPOINT.copy(altitudeMetres = stored.sentAltitude, holdSeconds = stored.sentHold)
        val read = WAYPOINT.copy(altitudeMetres = stored.readAltitude, holdSeconds = stored.readHold)

        val result = comparator.compare(Route(listOf(sent)), read(read), KEY)

        result shouldBeEqualTo Matches
    }

    @Test
    fun `GIVEN every kind of item equal WHEN comparing THEN matches`() {
        val items = listOf(TakeOff(10.0), WAYPOINT, ReturnToLaunch, Land)

        val result = comparator.compare(Route(items), read(*items.toTypedArray()), KEY)

        result shouldBeEqualTo Matches
    }

    // ArduCopter keeps 2.1 m as 209 cm (storage.csv).
    @ParameterizedTest
    @ValueSource(doubles = [2.08, 2.09, 2.1])
    fun `GIVEN 2,1 m kept as 209 cm WHEN the vehicle's altitude is within 1 cm of that THEN matches`(altitude: Double) {
        val route = Route(listOf(WAYPOINT.copy(altitudeMetres = 2.1)))

        val result = comparator.compare(route, read(WAYPOINT.copy(altitudeMetres = asFloat(altitude))), KEY)

        result shouldBeEqualTo Matches
    }

    @ParameterizedTest
    @ValueSource(doubles = [2.07, 2.11, Double.NaN, Double.POSITIVE_INFINITY])
    fun `GIVEN 2,1 m kept as 209 cm WHEN the vehicle's altitude is 2 cm off or not finite THEN the altitude differs`(
        altitude: Double,
    ) {
        val route = Route(listOf(WAYPOINT.copy(altitudeMetres = 2.1)))

        val result = comparator.compare(route, read(WAYPOINT.copy(altitudeMetres = asFloat(altitude))), KEY)

        result shouldBeEqualTo Differs(listOf(Altitude(0)))
    }

    @Test
    fun `GIVEN another take off altitude WHEN comparing THEN the altitude differs`() {
        val route = Route(listOf(TakeOff(10.0), ReturnToLaunch))

        val result = comparator.compare(route, read(TakeOff(10.02), ReturnToLaunch), KEY)

        result shouldBeEqualTo Differs(listOf(Altitude(0)))
    }

    @Test
    fun `GIVEN a latitude 1e-7 degrees off WHEN comparing THEN the position differs`() {
        val route = Route(listOf(TakeOff(10.0), WAYPOINT))

        val result = comparator.compare(route, read(TakeOff(10.0), WAYPOINT.copy(latitude = -35.3623716)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(1)))
    }

    @Test
    fun `GIVEN a longitude 1e-7 degrees off WHEN comparing THEN the position differs`() {
        val route = Route(listOf(TakeOff(10.0), WAYPOINT))

        val result = comparator.compare(route, read(TakeOff(10.0), WAYPOINT.copy(longitude = 149.1639216)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(1)))
    }

    @ParameterizedTest
    @ValueSource(doubles = [4.0, 6.0])
    fun `GIVEN a hold 1 s off WHEN comparing THEN the hold differs`(hold: Double) {
        val route = Route(listOf(WAYPOINT.copy(holdSeconds = 5.9)))

        val result = comparator.compare(route, read(WAYPOINT.copy(holdSeconds = hold)), KEY)

        result shouldBeEqualTo Differs(listOf(Hold(0)))
    }

    @ParameterizedTest
    @ValueSource(doubles = [Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY])
    fun `GIVEN values not finite on both sides WHEN comparing THEN none is equal`(value: Double) {
        val item = Waypoint(latitude = value, longitude = value, altitudeMetres = value, holdSeconds = value)

        val result = comparator.compare(Route(listOf(item)), read(item), KEY)

        result shouldBeEqualTo Differs(listOf(Position(0), Altitude(0), Hold(0)))
    }

    @Test
    fun `GIVEN only the latitude not a number WHEN the vehicle's is 0 THEN the position differs`() {
        val route = Route(listOf(WAYPOINT.copy(latitude = Double.NaN)))

        val result = comparator.compare(route, read(WAYPOINT.copy(latitude = 0.0)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(0)))
    }

    @Test
    fun `GIVEN only the longitude not a number WHEN the vehicle's is 0 THEN the position differs`() {
        val route = Route(listOf(WAYPOINT.copy(longitude = Double.NaN)))

        val result = comparator.compare(route, read(WAYPOINT.copy(longitude = 0.0)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(0)))
    }

    @Test
    fun `GIVEN the vehicle's latitude not a number WHEN the route's is 0 THEN the position differs`() {
        val route = Route(listOf(WAYPOINT.copy(latitude = 0.0)))

        val result = comparator.compare(route, read(WAYPOINT.copy(latitude = Double.NaN)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(0)))
    }

    @Test
    fun `GIVEN the vehicle's longitude not a number WHEN the route's is 0 THEN the position differs`() {
        val route = Route(listOf(WAYPOINT.copy(longitude = 0.0)))

        val result = comparator.compare(route, read(WAYPOINT.copy(longitude = Double.NaN)), KEY)

        result shouldBeEqualTo Differs(listOf(Position(0)))
    }

    @Test
    fun `GIVEN an RTL where the route lands WHEN comparing THEN the kind differs`() {
        val route = Route(listOf(TakeOff(10.0), Land))

        val result = comparator.compare(route, read(TakeOff(10.0), ReturnToLaunch), KEY)

        result shouldBeEqualTo Differs(listOf(Kind(1)))
    }

    @ParameterizedTest
    @MethodSource("otherKinds")
    fun `GIVEN a take off and a waypoint WHEN the vehicle holds other kinds THEN both kinds differ`(
        held: List<VehicleItem>,
    ) {
        val route = Route(listOf(TakeOff(10.0), WAYPOINT))

        val result = comparator.compare(route, read(VehicleMission.Items(held)), KEY)

        result shouldBeEqualTo Differs(listOf(Kind(0), Kind(1)))
    }

    @Test
    fun `GIVEN an item no route can hold WHEN comparing THEN the kind differs`() {
        val mission = VehicleMission.Items(listOf(VehicleItem.Known(TakeOff(10.0)), VehicleItem.Other))

        val result = comparator.compare(Route(listOf(TakeOff(10.0), Land)), read(mission), KEY)

        result shouldBeEqualTo Differs(listOf(Kind(1)))
    }

    @Test
    fun `GIVEN the vehicle holds one item more WHEN comparing THEN the count differs`() {
        val route = Route(listOf(TakeOff(10.0), WAYPOINT))

        val result = comparator.compare(route, read(TakeOff(10.0), WAYPOINT, ReturnToLaunch), KEY)

        result shouldBeEqualTo Differs(listOf(ItemCount(route = 2, vehicle = 3)))
    }

    @Test
    fun `GIVEN the vehicle holds one item less and another altitude WHEN comparing THEN says both`() {
        val route = Route(listOf(TakeOff(10.0), WAYPOINT))

        val result = comparator.compare(route, read(TakeOff(20.0)), KEY)

        result shouldBeEqualTo Differs(listOf(ItemCount(route = 2, vehicle = 1), Altitude(0)))
    }

    @Test
    fun `GIVEN the vehicle holds no mission WHEN comparing THEN the count differs`() {
        val route = Route(listOf(TakeOff(10.0), Land))

        val result = comparator.compare(route, read(), KEY)

        result shouldBeEqualTo Differs(listOf(ItemCount(route = 2, vehicle = 0)))
    }

    @Test
    fun `GIVEN an empty route WHEN the vehicle holds no mission either THEN differs`() {
        val route = Route(emptyList())

        val result = comparator.compare(route, read(), KEY)

        result shouldBeEqualTo Differs(listOf(EmptyRoute))
    }

    @Test
    fun `GIVEN a mission too long to download WHEN the route has as many items THEN the count differs`() {
        val route = Route(List(161) { WAYPOINT })

        val result = comparator.compare(route, read(VehicleMission.TooLong(161)), KEY)

        result shouldBeEqualTo Differs(listOf(ItemCount(route = 161, vehicle = 161)))
    }

    @Test
    fun `GIVEN an equal mission read on another connection WHEN comparing THEN is unknown`() {
        val route = Route(listOf(WAYPOINT))

        val result = comparator.compare(route, read(WAYPOINT), KEY.copy(connection = 4))

        result shouldBeEqualTo MissionComparison.Unknown
    }

    @Test
    fun `GIVEN an equal mission read from another vehicle WHEN comparing THEN is unknown`() {
        val route = Route(listOf(WAYPOINT))

        val result = comparator.compare(route, read(WAYPOINT), KEY.copy(systemId = SystemId(2)))

        result shouldBeEqualTo MissionComparison.Unknown
    }

    @Test
    fun `GIVEN an equal mission WHEN there is no current key THEN is unknown`() {
        val route = Route(listOf(WAYPOINT))

        val result = comparator.compare(route, read(WAYPOINT), currentKey = null)

        result shouldBeEqualTo MissionComparison.Unknown
    }

    @ParameterizedTest
    @MethodSource("unknownReasons")
    fun `GIVEN no complete download WHEN comparing THEN is unknown`(reason: UnknownReason) {
        val route = Route(listOf(WAYPOINT))

        val result = comparator.compare(route, MissionRead.Unknown(reason), KEY)

        result shouldBeEqualTo MissionComparison.Unknown
    }

    /** One row of `route/storage.csv`: what ArduCopter SITL gave back of the item it was sent. */
    data class Stored(val sentAltitude: Double, val sentHold: Double, val readAltitude: Double, val readHold: Double)

    companion object {

        @JvmStatic
        fun storedItems(): List<Stored> = readFixture("route/storage.csv")
            .decodeToString()
            .lines()
            .filter { line -> line.isNotBlank() && !line.startsWith("#") }
            .drop(1)
            .map { line ->
                val values = line.split(",").map(String::toDouble)
                Stored(sentAltitude = values[0], sentHold = values[1], readAltitude = values[2], readHold = values[3])
            }

        @JvmStatic
        fun otherKinds(): List<List<VehicleItem>> = listOf(
            listOf(VehicleItem.Other, VehicleItem.Other),
            listOf(VehicleItem.Known(WAYPOINT), VehicleItem.Known(TakeOff(10.0))),
        )

        @JvmStatic
        fun unknownReasons(): List<UnknownReason> = listOf(
            UnknownReason.NotRead,
            UnknownReason.Reading,
            UnknownReason.Uploading,
            UnknownReason.Failed(ReadFailure.NoAnswer),
        )
    }
}

private fun read(vararg items: RouteItem) = read(VehicleMission.Items(items.map(VehicleItem::Known)))

private fun read(mission: VehicleMission) = MissionRead.Read(KEY, mission, startedAt = TestTimeSource().markNow())

/** As MISSION_ITEM_INT carries it. */
private fun asFloat(value: Double): Double = value.toFloat().toDouble()

private val KEY = CommandKey(SystemId(1), connection = 3)
private val WAYPOINT =
    Waypoint(latitude = -35.3623715, longitude = 149.1639215, altitudeMetres = 10.0, holdSeconds = 5.0)
