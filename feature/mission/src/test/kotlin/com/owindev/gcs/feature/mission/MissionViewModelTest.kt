package com.owindev.gcs.feature.mission

import app.cash.turbine.test
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

@Tag("REQ-061")
class MissionViewModelTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val activeTelemetry = MutableStateFlow<Telemetry?>(null)
    private val telemetry: TelemetryRepository = mockk()
    private val routes: SavedRouteRepository = mockk()

    private lateinit var viewModel: MissionViewModel

    @BeforeEach
    fun setUp() {
        every { telemetry.activeTelemetry } returns activeTelemetry
        viewModel = MissionViewModel(RouteDraft(routes), telemetry)
    }

    @Test
    fun `GIVEN a new route WHEN the map is tapped THEN a waypoint is added before the end and selected`() = runTest {
        viewModel.state.test {
            skipItems(1)

            viewModel.onMapTapped(LATITUDE, LONGITUDE)
            val result = expectMostRecentItem()

            result.route.items shouldBeEqualTo listOf(TAKE_OFF, waypoint(), RouteItem.ReturnToLaunch)
            result.selected shouldBeEqualTo 1
            result.canDelete shouldBeEqualTo true
        }
    }

    @Test
    fun `GIVEN a route of 160 items WHEN the map is tapped THEN nothing is added and the screen says it is full`() =
        runTest {
            repeat(FULL_ROUTE_WAYPOINTS) { viewModel.onMapTapped(LATITUDE, LONGITUDE) }
            viewModel.state.test {
                skipItems(1)

                viewModel.onMapTapped(OTHER_LATITUDE, OTHER_LONGITUDE)
                val result = awaitItem()

                result.route.items.size shouldBeEqualTo 160
                result.full shouldBeEqualTo true
            }
        }

    @Test
    fun `GIVEN a full route WHEN a waypoint is deleted THEN the screen no longer says it is full`() = runTest {
        repeat(FULL_ROUTE_WAYPOINTS + 1) { viewModel.onMapTapped(LATITUDE, LONGITUDE) }
        viewModel.state.test {
            skipItems(1)

            viewModel.onDeleteSelected()
            val result = awaitItem()

            result.route.items.size shouldBeEqualTo 159
            result.full shouldBeEqualTo false
        }
    }

    @Test
    fun `GIVEN a waypoint WHEN it is dragged THEN it moves and is selected`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.state.test {
            skipItems(1)

            viewModel.onWaypointMoved(item = 1, OTHER_LATITUDE, OTHER_LONGITUDE)
            val result = awaitItem()

            result.route.items[1] shouldBeEqualTo waypoint(OTHER_LATITUDE, OTHER_LONGITUDE)
            result.selected shouldBeEqualTo 1
        }
    }

    @Test
    fun `GIVEN a selected waypoint WHEN deleting THEN it is removed and nothing is selected`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.state.test {
            skipItems(1)

            viewModel.onDeleteSelected()
            val result = awaitItem()

            result.route.items shouldBeEqualTo listOf(TAKE_OFF, RouteItem.ReturnToLaunch)
            result.selected shouldBeEqualTo null
            result.canDelete shouldBeEqualTo false
        }
    }

    @Test
    fun `GIVEN two waypoints WHEN the first is selected THEN it is the one deleted`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onMapTapped(OTHER_LATITUDE, OTHER_LONGITUDE)
        viewModel.onItemSelected(item = 1)
        viewModel.state.test {
            skipItems(1)

            viewModel.onDeleteSelected()
            val result = awaitItem()

            result.route.items shouldBeEqualTo listOf(
                TAKE_OFF,
                waypoint(OTHER_LATITUDE, OTHER_LONGITUDE),
                RouteItem.ReturnToLaunch,
            )
        }
    }

    @Test
    fun `GIVEN a selected waypoint WHEN the take off is selected THEN it is selected and cannot be deleted`() =
        runTest {
            viewModel.onMapTapped(LATITUDE, LONGITUDE)

            viewModel.onItemSelected(item = 0)
            viewModel.state.test {
                val result = expectMostRecentItem()

                result.selected shouldBeEqualTo 0
                result.canDelete shouldBeEqualTo false
            }
        }

    @ParameterizedTest
    @ValueSource(ints = [2, 3, -1])
    fun `GIVEN a selected waypoint WHEN the end or no item is selected THEN the waypoint stays selected`(item: Int) =
        runTest {
            viewModel.onMapTapped(LATITUDE, LONGITUDE)

            viewModel.onItemSelected(item)
            viewModel.state.test {
                val result = expectMostRecentItem()

                result.selected shouldBeEqualTo 1
            }
        }

    @Test
    fun `GIVEN a route returning to launch WHEN landing is chosen THEN the route ends with a land`() = runTest {
        viewModel.state.test {
            skipItems(1)

            viewModel.onEndChosen(RouteEnd.LAND)
            val result = awaitItem()

            result.route.items shouldBeEqualTo listOf(TAKE_OFF, RouteItem.Land)
            result.end shouldBeEqualTo RouteEnd.LAND
        }
    }

    @Test
    fun `GIVEN a waypoint's altitude typed WHEN it is applied THEN the route takes it`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "45")

        viewModel.onApplyTyped(item = 1)
        viewModel.state.test {
            val result = expectMostRecentItem()

            result.route.items[1] shouldBeEqualTo waypoint().copy(altitudeMetres = 45.0)
            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN 200 m typed WHEN it is applied THEN it is refused, kept as typed, and the route stays as it was`() =
        runTest {
            viewModel.onMapTapped(LATITUDE, LONGITUDE)
            viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "200")

            viewModel.onApplyTyped(item = 1)
            viewModel.state.test {
                val result = expectMostRecentItem()

                result.route.items[1] shouldBeEqualTo waypoint()
                viewModel.typed shouldBeEqualTo TypedItem(altitude = "200")
                result.refused shouldBeEqualTo setOf(ItemField.ALTITUDE)
            }
        }

    @Test
    fun `GIVEN a selected waypoint WHEN both its fields are typed THEN both wait and the route stays as it was`() =
        runTest {
            viewModel.onMapTapped(LATITUDE, LONGITUDE)

            viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "45")
            viewModel.onItemTyping(item = 1, ItemField.HOLD, "7")
            viewModel.state.test {
                val result = expectMostRecentItem()

                result.route.items[1] shouldBeEqualTo waypoint()
                viewModel.typed shouldBeEqualTo TypedItem(altitude = "45", hold = "7")
                result.refused shouldBeEqualTo emptySet()
            }
        }

    @Test
    fun `GIVEN a selected waypoint WHEN another item's field is typed THEN nothing waits`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)

        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "45")
        viewModel.state.test {
            val result = expectMostRecentItem()

            result.route.items[1] shouldBeEqualTo waypoint()
            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN an altitude typed WHEN another item's values are applied THEN nothing changes`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "45")

        viewModel.onApplyTyped(item = 0)
        viewModel.state.test {
            val result = expectMostRecentItem()

            result.route.items[1] shouldBeEqualTo waypoint()
            viewModel.typed shouldBeEqualTo TypedItem(altitude = "45")
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN refused values WHEN valid ones are applied THEN nothing waits any more`() = runTest {
        refuseAltitude()

        viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "45")
        viewModel.onApplyTyped(item = 1)
        viewModel.state.test {
            val result = expectMostRecentItem()

            result.route.items[1] shouldBeEqualTo waypoint().copy(altitudeMetres = 45.0)
            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN refused values WHEN another item is selected THEN they go with it`() = runTest {
        refuseAltitude()

        viewModel.onItemSelected(item = 0)
        viewModel.state.test {
            val result = expectMostRecentItem()

            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN refused values WHEN the map is tapped THEN they go with their item`() = runTest {
        refuseAltitude()

        viewModel.onMapTapped(OTHER_LATITUDE, OTHER_LONGITUDE)
        viewModel.state.test {
            val result = expectMostRecentItem()

            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN refused values WHEN the waypoint is deleted THEN they go with it`() = runTest {
        refuseAltitude()

        viewModel.onDeleteSelected()
        viewModel.state.test {
            val result = expectMostRecentItem()

            viewModel.typed shouldBeEqualTo TypedItem()
            result.refused shouldBeEqualTo emptySet()
        }
    }

    @Test
    fun `GIVEN refused values WHEN the end is chosen THEN they stay, still shown`() = runTest {
        refuseAltitude()

        viewModel.onEndChosen(RouteEnd.LAND)
        viewModel.state.test {
            val result = expectMostRecentItem()

            viewModel.typed shouldBeEqualTo TypedItem(altitude = "200")
            result.refused shouldBeEqualTo setOf(ItemField.ALTITUDE)
        }
    }

    @Test
    fun `GIVEN refused values WHEN the same waypoint is dragged THEN they stay, still shown`() = runTest {
        refuseAltitude()

        viewModel.onWaypointMoved(item = 1, OTHER_LATITUDE, OTHER_LONGITUDE)
        viewModel.state.test {
            val result = expectMostRecentItem()

            viewModel.typed shouldBeEqualTo TypedItem(altitude = "200")
            result.refused shouldBeEqualTo setOf(ItemField.ALTITUDE)
        }
    }

    @Test
    fun `GIVEN a position typed WHEN it is applied THEN the route is the same as after a drag there`() = runTest {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onWaypointMoved(item = 1, latitude = -OTHER_LATITUDE, longitude = -OTHER_LONGITUDE)
        val dragged = viewModel.state.first { it.route.items.size > 2 }.route
        viewModel.onWaypointMoved(item = 1, LATITUDE, LONGITUDE)

        viewModel.onItemTyping(item = 1, ItemField.LATITUDE, "40,5")
        viewModel.onHemisphereChosen(item = 1, Hemisphere.SOUTH)
        viewModel.onItemTyping(item = 1, ItemField.LONGITUDE, "3,5")
        viewModel.onHemisphereChosen(item = 1, Hemisphere.EAST)
        viewModel.onApplyTyped(item = 1)
        viewModel.state.test {
            val result = expectMostRecentItem()

            result.route shouldBeEqualTo dragged
            viewModel.typed shouldBeEqualTo TypedItem()
        }
    }

    @Test
    fun `GIVEN a refused position and an altitude typed WHEN the waypoint is dragged THEN only the altitude waits`() =
        runTest {
            viewModel.onMapTapped(LATITUDE, LONGITUDE)
            viewModel.onItemTyping(item = 1, ItemField.LATITUDE, "91")
            viewModel.onItemTyping(item = 1, ItemField.LONGITUDE, "181")
            viewModel.onHemisphereChosen(item = 1, Hemisphere.SOUTH)
            viewModel.onHemisphereChosen(item = 1, Hemisphere.EAST)
            viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "200")
            viewModel.onApplyTyped(item = 1)

            viewModel.onWaypointMoved(item = 1, OTHER_LATITUDE, OTHER_LONGITUDE)
            viewModel.state.test {
                val result = expectMostRecentItem()

                result.route.items[1] shouldBeEqualTo waypoint(OTHER_LATITUDE, OTHER_LONGITUDE)
                viewModel.typed shouldBeEqualTo TypedItem(altitude = "200")
                result.refused shouldBeEqualTo setOf(ItemField.ALTITUDE)
            }
        }

    @Test
    fun `GIVEN a position typed WHEN the map gives the waypoint none THEN it still waits`() {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onItemTyping(item = 1, ItemField.LATITUDE, "41")

        viewModel.onWaypointMoved(item = 1, latitude = Double.NaN, longitude = LONGITUDE)
        val result = viewModel.typed

        result shouldBeEqualTo TypedItem(latitude = "41")
    }

    @Test
    fun `GIVEN a position typed WHEN the end is chosen THEN it still waits`() {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onItemTyping(item = 1, ItemField.LATITUDE, "41")

        viewModel.onEndChosen(RouteEnd.LAND)
        val result = viewModel.typed

        result shouldBeEqualTo TypedItem(latitude = "41")
    }

    @Test
    fun `GIVEN a selected waypoint WHEN another item's hemisphere is chosen THEN nothing waits`() {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)

        viewModel.onHemisphereChosen(item = 2, Hemisphere.SOUTH)
        val result = viewModel.typed

        result shouldBeEqualTo TypedItem()
    }

    @Test
    fun `GIVEN the vehicle sent its home WHEN shown THEN the route is drawn around it`() = runTest {
        activeTelemetry.value = Telemetry(origin = DataOrigin.LIVE, home = Timed(HOME, TestTimeSource().markNow()))

        viewModel.state.test {
            val result = expectMostRecentItem()

            result.home shouldBeEqualTo HOME
        }
    }

    @Test
    fun `GIVEN no vehicle WHEN shown THEN there is no home`() = runTest {
        activeTelemetry.value = null

        viewModel.state.test {
            val result = expectMostRecentItem()

            result.home shouldBeEqualTo null
        }
    }

    private fun refuseAltitude() {
        viewModel.onMapTapped(LATITUDE, LONGITUDE)
        viewModel.onItemTyping(item = 1, ItemField.ALTITUDE, "200")
        viewModel.onApplyTyped(item = 1)
    }

    private companion object {
        const val LATITUDE = 40.25
        const val LONGITUDE = -3.75
        const val OTHER_LATITUDE = 40.5
        const val OTHER_LONGITUDE = -3.5
        const val FULL_ROUTE_WAYPOINTS = 158

        val TAKE_OFF = RouteItem.TakeOff(altitudeMetres = 10.0)
        val HOME = Home(latitude = LATITUDE, longitude = LONGITUDE, altitudeMsl = 650.0)

        fun waypoint(latitude: Double = LATITUDE, longitude: Double = LONGITUDE) =
            RouteItem.Waypoint(latitude, longitude, altitudeMetres = 30.0, holdSeconds = 0.0)
    }
}
