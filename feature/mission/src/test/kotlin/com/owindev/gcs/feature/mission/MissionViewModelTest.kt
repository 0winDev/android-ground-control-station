package com.owindev.gcs.feature.mission

import app.cash.turbine.test
import com.owindev.gcs.core.domain.link.DataOrigin
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.telemetry.Home
import com.owindev.gcs.core.domain.telemetry.Telemetry
import com.owindev.gcs.core.domain.telemetry.TelemetryRepository
import com.owindev.gcs.core.domain.telemetry.Timed
import com.owindev.gcs.core.testing.MainDispatcherExtension
import io.mockk.every
import io.mockk.mockk
import kotlin.time.TestTimeSource
import kotlinx.coroutines.flow.MutableStateFlow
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

    private lateinit var viewModel: MissionViewModel

    @BeforeEach
    fun setUp() {
        every { telemetry.activeTelemetry } returns activeTelemetry
        viewModel = MissionViewModel(telemetry)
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
