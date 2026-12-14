package com.owindev.gcs.feature.mission

import app.cash.turbine.test
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.RouteEnd
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.saved.WriteResult
import com.owindev.gcs.core.testing.MainDispatcherExtension
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.coVerifyOnce
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

@Tag("REQ-061")
class SavedRoutesEditorTest {

    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val routes: SavedRouteRepository = mockk()
    private val check: LiveRouteCheck = mockk()
    private val kept = MutableStateFlow(listOf(SOUTH, NORTH))
    private val draft = RouteDraft(routes)

    private lateinit var viewModel: MissionViewModel

    @BeforeEach
    fun setUp() {
        every { check.of(any()) } answers { firstArg() }
        every { routes.routes } returns kept
        viewModel = MissionViewModel(draft, check, noUploads())
    }

    @Test
    fun `GIVEN saved routes WHEN the list opens THEN they are by name and follow the storage`() {
        viewModel.savedRoutes.onShow()
        val opened = viewModel.savedRoutes.state.value

        kept.value = listOf(SOUTH, NORTH, ACCENTED)
        val result = viewModel.savedRoutes.state.value

        opened shouldBeEqualTo SavedRoutesState(routes = listOf(NORTH, SOUTH))
        result shouldBeEqualTo SavedRoutesState(routes = listOf(ACCENTED, NORTH, SOUTH))
    }

    @Test
    fun `GIVEN a storage that fails WHEN the list opens THEN it is unreadable, never empty`() {
        every { routes.routes } returns emptyFlow()

        viewModel.savedRoutes.onShow()
        val result = viewModel.savedRoutes.state.value

        result shouldBeEqualTo SavedRoutesState(routes = null, unreadable = true)
    }

    @Test
    fun `GIVEN nothing to lose WHEN a route is opened THEN it is in the editor, saved, and the list closes`() {
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))
        val result = draft.state.value

        result shouldBeEqualTo openedState(NORTH)
        result.unsaved shouldBeEqualTo false
        viewModel.savedRoutes.state.value shouldBeEqualTo null
    }

    @Test
    fun `GIVEN an opened route WHEN the screen reads the state THEN it has the new one and its edits`() = runTest {
        viewModel.state.test {
            viewModel.savedRoutes.onShow()
            viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))
            val opened = expectMostRecentItem()
            passDoubleTap()
            viewModel.onItemSelected(item = 0)
            val result = expectMostRecentItem()

            opened shouldBeEqualTo openedState(NORTH)
            result shouldBeEqualTo openedState(NORTH).copy(selected = 0)
        }
    }

    @Test
    fun `GIVEN unsaved changes WHEN a route is opened THEN it asks and opens only on a yes`() {
        draft.state.value = UNSAVED
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))
        val asked = viewModel.savedRoutes.state.value?.asking
        val before = draft.state.value
        viewModel.savedRoutes.onConfirm()
        val result = draft.state.value

        asked shouldBeEqualTo RouteAction.Open(NORTH)
        before shouldBeEqualTo UNSAVED
        result shouldBeEqualTo openedState(NORTH)
    }

    @Test
    fun `GIVEN unsaved changes WHEN a new route is refused THEN the draft stays and the list is back`() {
        draft.state.value = UNSAVED
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onAction(RouteAction.New)

        viewModel.savedRoutes.onCancel()
        val result = viewModel.savedRoutes.state.value

        result shouldBeEqualTo SavedRoutesState(routes = listOf(NORTH, SOUTH))
        draft.state.value shouldBeEqualTo UNSAVED
    }

    @Test
    fun `GIVEN a saved route in the editor WHEN a new one starts THEN it is untouched, with no name or id`() {
        draft.state.value = openedState(NORTH)
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.New)
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState(session = 2)
        viewModel.savedRoutes.state.value shouldBeEqualTo null
    }

    @Test
    fun `GIVEN an altitude typed and not applied WHEN a new route starts THEN it asks and the text goes with a yes`() {
        viewModel.onItemSelected(item = 0)
        viewModel.onItemTyping(item = 0, ItemField.ALTITUDE, "15")
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.New)
        val asked = viewModel.savedRoutes.state.value?.asking
        viewModel.savedRoutes.onConfirm()
        val result = viewModel.typed

        asked shouldBeEqualTo RouteAction.New
        result shouldBeEqualTo TypedItem()
    }

    @Test
    fun `GIVEN a radius typed and not applied WHEN a route is opened THEN it asks and the settings close`() {
        viewModel.settings.onToggle()
        viewModel.settings.onTyping(SettingField.RADIUS, "300")
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))
        val asked = viewModel.savedRoutes.state.value?.asking
        viewModel.savedRoutes.onConfirm()
        val result = viewModel.settings.typed

        asked shouldBeEqualTo RouteAction.Open(NORTH)
        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN nothing to lose WHEN a route is deleted THEN it is asked first`() {
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.Delete(NORTH))
        val result = viewModel.savedRoutes.state.value?.asking

        result shouldBeEqualTo RouteAction.Delete(NORTH)
        coVerifyNever {
            routes.delete(any())
        }
    }

    @Test
    fun `GIVEN a delete asked WHEN the operator says yes THEN it is deleted and the list stays`() {
        coEvery { routes.delete(NORTH.id) } returns WriteResult.Done
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onAction(RouteAction.Delete(NORTH))

        viewModel.savedRoutes.onConfirm()
        val result = viewModel.savedRoutes.state.value

        result shouldBeEqualTo SavedRoutesState(routes = listOf(NORTH, SOUTH))
        coVerifyOnce {
            routes.delete(NORTH.id)
        }
    }

    @Test
    fun `GIVEN the storage fails WHEN a route is deleted THEN the list says so until the next action`() {
        coEvery { routes.delete(NORTH.id) } returns WriteResult.StorageFailed
        viewModel.savedRoutes.onShow()

        viewModel.savedRoutes.onAction(RouteAction.Delete(NORTH))
        viewModel.savedRoutes.onConfirm()
        val failed = viewModel.savedRoutes.state.value?.problem
        viewModel.savedRoutes.onAction(RouteAction.Delete(NORTH))
        val result = viewModel.savedRoutes.state.value?.problem

        failed shouldBeEqualTo RouteProblem.NOT_DELETED
        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN a listed route that is gone WHEN opened THEN the list says so and the draft stays with its text`() {
        viewModel.savedRoutes.onShow()
        viewModel.settings.onToggle()

        viewModel.savedRoutes.onAction(RouteAction.Open(ACCENTED))
        val result = viewModel.savedRoutes.state.value?.problem

        result shouldBeEqualTo RouteProblem.NOT_OPENED
        draft.state.value shouldBeEqualTo MissionUiState()
        viewModel.settings.typed shouldBeEqualTo TypedSettings()
    }

    @Test
    fun `GIVEN a route slow to open WHEN the list is closed THEN it never reaches the editor`() {
        val read = slowReads()
        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))

        viewModel.savedRoutes.onClose()
        read.complete(listOf(NORTH))
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN a route slow to open WHEN another is opened THEN only the last one reaches the editor`() {
        val read = slowReads()
        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))

        viewModel.savedRoutes.onAction(RouteAction.Open(SOUTH))
        read.complete(listOf(NORTH, SOUTH))
        val result = draft.state.value

        result shouldBeEqualTo openedState(SOUTH)
    }

    @Test
    fun `GIVEN a closed list WHEN a late tap arrives THEN nothing is opened or asked`() {
        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))

        val result = viewModel.savedRoutes.state.value

        result shouldBeEqualTo null
        draft.state.value shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN a yes already given WHEN it is tapped again THEN nothing more is deleted`() {
        coEvery { routes.delete(NORTH.id) } returns WriteResult.Done
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onAction(RouteAction.Delete(NORTH))

        repeat(2) { viewModel.savedRoutes.onConfirm() }

        coVerifyOnce {
            routes.delete(NORTH.id)
        }
    }

    @Test
    fun `GIVEN a route slow to open WHEN another is about to be deleted THEN the question stays and nothing opens`() {
        val read = slowReads()
        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))

        viewModel.savedRoutes.onAction(RouteAction.Delete(SOUTH))
        read.complete(listOf(NORTH, SOUTH))
        val result = viewModel.savedRoutes.state.value?.asking

        result shouldBeEqualTo RouteAction.Delete(SOUTH)
        draft.state.value shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN a route just opened WHEN a double tap's second tap reaches the editor THEN the route stays as opened`() {
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onAction(RouteAction.Open(NORTH))

        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        viewModel.onEndChosen(RouteEnd.LAND)
        viewModel.onItemSelected(item = 0)
        val result = draft.state.value

        result shouldBeEqualTo openedState(NORTH)
    }

    @Test
    fun `GIVEN a waypoint selected WHEN the list covers it THEN it is neither moved nor deleted`() {
        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        val before = draft.state.value
        viewModel.savedRoutes.onShow()

        viewModel.onWaypointMoved(item = 1, latitude = 40.5, longitude = -3.5)
        viewModel.onDeleteSelected()
        val result = draft.state.value

        result shouldBeEqualTo before
    }

    @Test
    fun `GIVEN a list closed and opened again WHEN the first wait ends THEN it still covers the editor`() {
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onClose()
        viewModel.savedRoutes.onShow()
        passDoubleTap()

        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN a list closed twice and opened again WHEN the waits end THEN it still covers the editor`() {
        viewModel.savedRoutes.onShow()
        repeat(2) { viewModel.savedRoutes.onClose() }
        viewModel.savedRoutes.onShow()
        passDoubleTap()

        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState()
    }

    @Test
    fun `GIVEN an item open WHEN the settings open just after the list closed THEN the item still closes`() {
        viewModel.onItemSelected(item = 0)
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onClose()

        viewModel.settings.onToggle()
        val result = draft.state.value.selected

        result shouldBeEqualTo null
        viewModel.settings.typed shouldBeEqualTo TypedSettings()
    }

    @Test
    fun `GIVEN a list closed WHEN a double tap's time has passed THEN the map takes taps again`() {
        viewModel.savedRoutes.onShow()
        viewModel.savedRoutes.onClose()

        passDoubleTap()

        viewModel.onMapTapped(latitude = 40.25, longitude = -3.75)
        val result = draft.state.value.waypointCount

        result shouldBeEqualTo 1
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun passDoubleTap() = mainDispatcher.testDispatcher.scheduler.advanceTimeBy(501)

    /** Opens the list, then holds what the storage gives from here on. */
    private fun slowReads(): CompletableDeferred<List<SavedRoute>> {
        val read: CompletableDeferred<List<SavedRoute>> = CompletableDeferred()
        val slow: Flow<List<SavedRoute>> = flow { emit(read.await()) }
        viewModel.savedRoutes.onShow()
        every { routes.routes } returns slow
        return read
    }

    private fun openedState(saved: SavedRoute) =
        MissionUiState(route = saved.route, name = saved.name, saved = saved, session = 1)

    private companion object {
        val NORTH = saved(id = 8, name = "north field", radius = 300.0)
        val SOUTH = saved(id = 7, name = "South field", radius = 200.0)
        val ACCENTED = saved(id = 9, name = "Árbol", radius = 100.0)
        val UNSAVED = MissionUiState(name = NORTH.name)

        fun saved(id: Long, name: String, radius: Double): SavedRoute {
            val route: Route = RouteEditing.newRoute().copy(geofenceRadiusMetres = radius)
            return SavedRoute(RouteId(id), checkNotNull(RouteName.of(name)), route)
        }
    }
}
