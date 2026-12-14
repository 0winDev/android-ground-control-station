package com.owindev.gcs.feature.mission

import com.owindev.gcs.core.domain.route.FlightRoute
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteEditing
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.saved.WriteResult
import com.owindev.gcs.core.testing.coVerifyNever
import com.owindev.gcs.core.testing.coVerifyOnce
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-061")
class RouteDraftTest {

    private val routes: SavedRouteRepository = mockk()

    private lateinit var draft: RouteDraft

    @BeforeEach
    fun setUp() {
        draft = RouteDraft(routes)
        draft.state.value = MissionUiState(route = ROUTE, name = NAME)
    }

    @Test
    fun `GIVEN a route never saved WHEN saved THEN it is kept as new and nothing is unsaved`() = runTest {
        coEvery { routes.save(NAME, ROUTE) } returns SaveResult.Saved(ID)

        draft.save(NAME)
        val result = draft.state.value

        result.saved shouldBeEqualTo SavedRoute(ID, NAME, ROUTE)
        result.unsaved shouldBeEqualTo false
        result.saveFailed shouldBeEqualTo false
    }

    @Test
    fun `GIVEN a saved route edited WHEN saved THEN it replaces the one kept`() = runTest {
        draft.state.value = draft.state.value.copy(route = EDITED, saved = SavedRoute(ID, NAME, ROUTE))
        coEvery { routes.replace(ID, NAME, EDITED) } returns WriteResult.Done

        draft.save(NAME)
        val result = draft.state.value.saved

        result shouldBeEqualTo SavedRoute(ID, NAME, EDITED)
        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN a saved route renamed WHEN saved THEN the one kept takes the new name and no copy is made`() = runTest {
        draft.state.value = draft.state.value.copy(name = OTHER_NAME, saved = SavedRoute(ID, NAME, ROUTE))
        coEvery { routes.replace(ID, OTHER_NAME, ROUTE) } returns WriteResult.Done

        draft.save(OTHER_NAME)
        val result = draft.state.value.saved

        result shouldBeEqualTo SavedRoute(ID, OTHER_NAME, ROUTE)
        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN a saved route deleted meanwhile WHEN saved THEN it is kept as new`() = runTest {
        draft.state.value = draft.state.value.copy(route = EDITED, saved = SavedRoute(ID, NAME, ROUTE))
        coEvery { routes.replace(ID, NAME, EDITED) } returns WriteResult.NotFound
        coEvery { routes.save(NAME, EDITED) } returns SaveResult.Saved(OTHER_ID)

        draft.save(NAME)
        val result = draft.state.value.saved

        result shouldBeEqualTo SavedRoute(OTHER_ID, NAME, EDITED)
    }

    @Test
    fun `GIVEN the storage fails WHEN first saving THEN it says so and the route stays unsaved`() = runTest {
        coEvery { routes.save(NAME, ROUTE) } returns SaveResult.StorageFailed

        draft.save(NAME)
        val result = draft.state.value

        result.saveFailed shouldBeEqualTo true
        result.saved shouldBeEqualTo null
        result.unsaved shouldBeEqualTo true
    }

    @Test
    fun `GIVEN the storage fails WHEN saving again THEN the last saved version stays and no copy is made`() = runTest {
        val kept = SavedRoute(ID, NAME, ROUTE)
        draft.state.value = draft.state.value.copy(route = EDITED, saved = kept)
        coEvery { routes.replace(ID, NAME, EDITED) } returns WriteResult.StorageFailed

        draft.save(NAME)
        val result = draft.state.value

        result.saveFailed shouldBeEqualTo true
        result.saved shouldBeEqualTo kept
        coVerifyNever {
            routes.save(any(), any())
        }
    }

    @Test
    fun `GIVEN a failed save WHEN trying again THEN the failure is gone while it writes`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        draft.state.value = draft.state.value.copy(saveFailed = true)
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }

        val job = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }
        val result = draft.state.value.saveFailed
        written.complete(SaveResult.Saved(ID))
        job.join()

        result shouldBeEqualTo false
    }

    @Test
    fun `GIVEN a first save being written WHEN the editor closes THEN it ends and its id is kept`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        job.cancel()
        written.complete(SaveResult.Saved(ID))
        job.cancelAndJoin()
        val result = draft.state.value.saved

        result shouldBeEqualTo SavedRoute(ID, NAME, ROUTE)
    }

    @Test
    fun `GIVEN a save being written WHEN the route is edited THEN the edit stays unsaved`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        draft.state.value = draft.state.value.copy(route = EDITED)
        written.complete(SaveResult.Saved(ID))
        job.join()
        val result = draft.state.value

        result.route shouldBeEqualTo EDITED
        result.unsaved shouldBeEqualTo true
    }

    @Test
    fun `GIVEN a first save being written WHEN saving again THEN the second replaces it`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        coEvery { routes.replace(ID, NAME, ROUTE) } returns WriteResult.Done
        val jobs = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) } }

        written.complete(SaveResult.Saved(ID))
        jobs.joinAll()

        coVerifyOnce {
            routes.save(NAME, ROUTE)
            routes.replace(ID, NAME, ROUTE)
        }
    }

    @Test
    fun `GIVEN a save being written and one queued WHEN another is opened THEN both end on the first`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        coEvery { routes.replace(ID, NAME, EDITED) } returns WriteResult.Done
        every { routes.routes } returns flowOf(listOf(OTHER))
        val first = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }
        draft.state.value = draft.state.value.copy(route = EDITED)
        val queued = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        val opening = launch(start = CoroutineStart.UNDISPATCHED) { draft.open(OTHER_ID) }
        written.complete(SaveResult.Saved(ID))
        joinAll(first, queued, opening)
        val result = draft.state.value

        result shouldBeEqualTo OPENED_OTHER
        coVerifyOnce {
            routes.save(NAME, ROUTE)
            routes.replace(ID, NAME, EDITED)
        }
    }

    @Test
    fun `GIVEN saves held open WHEN a new route starts THEN they end on the old one and the new stays new`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        coEvery { routes.replace(ID, NAME, ROUTE) } returns WriteResult.StorageFailed
        val jobs = List(2) { launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) } }

        draft.startNew()
        draft.state.update { it.copy(saveFailed = true) }
        written.complete(SaveResult.Saved(ID))
        jobs.joinAll()
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState(saveFailed = true, session = 1)
        coVerifyOnce {
            routes.save(NAME, ROUTE)
            routes.replace(ID, NAME, ROUTE)
        }
    }

    @Test
    fun `GIVEN a route being replaced WHEN it is opened again THEN it waits and reads what was written`() = runTest {
        val written: CompletableDeferred<WriteResult> = CompletableDeferred()
        var kept = SavedRoute(ID, NAME, ROUTE)
        draft.state.value = MissionUiState(route = EDITED, name = NAME, saved = kept)
        coEvery { routes.replace(ID, NAME, EDITED) } coAnswers {
            written.await().also { kept = SavedRoute(ID, NAME, EDITED) }
        }
        every { routes.routes } answers { flowOf(listOf(kept)) }
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        val opening = launch(start = CoroutineStart.UNDISPATCHED) { draft.open(ID) }
        written.complete(WriteResult.Done)
        joinAll(saving, opening)
        val result = draft.state.value

        result shouldBeEqualTo
            MissionUiState(route = EDITED, name = NAME, saved = SavedRoute(ID, NAME, EDITED), session = 1)
    }

    @Test
    fun `GIVEN a first save being written WHEN another is deleted THEN the save keeps its id`() = runTest {
        val written: CompletableDeferred<SaveResult> = CompletableDeferred()
        coEvery { routes.save(NAME, ROUTE) } coAnswers { written.await() }
        coEvery { routes.delete(OTHER_ID) } returns WriteResult.Done
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        val deleting = launch(start = CoroutineStart.UNDISPATCHED) { draft.delete(OTHER_ID) }
        written.complete(SaveResult.Saved(ID))
        joinAll(saving, deleting)
        val result = draft.state.value.saved

        result shouldBeEqualTo SavedRoute(ID, NAME, ROUTE)
    }

    @Test
    fun `GIVEN the open route being replaced WHEN deleted THEN it goes after the write and is unsaved`() = runTest {
        val written: CompletableDeferred<WriteResult> = CompletableDeferred()
        draft.state.value = MissionUiState(route = EDITED, name = NAME, saved = SavedRoute(ID, NAME, ROUTE))
        coEvery { routes.replace(ID, NAME, EDITED) } coAnswers { written.await() }
        coEvery { routes.delete(ID) } returns WriteResult.Done
        val saving = launch(start = CoroutineStart.UNDISPATCHED) { draft.save(NAME) }

        val deleting = launch(start = CoroutineStart.UNDISPATCHED) { draft.delete(ID) }
        written.complete(WriteResult.Done)
        joinAll(saving, deleting)
        val result = draft.state.value

        result shouldBeEqualTo MissionUiState(route = EDITED, name = NAME)
        result.unsaved shouldBeEqualTo true
    }

    @Test
    fun `GIVEN the open route being deleted WHEN the editor closes THEN the draft still turns unsaved`() = runTest {
        val written: CompletableDeferred<WriteResult> = CompletableDeferred()
        draft.state.value = draft.state.value.copy(saved = SavedRoute(ID, NAME, ROUTE))
        coEvery { routes.delete(ID) } coAnswers { written.await() }
        val job = launch(start = CoroutineStart.UNDISPATCHED) { draft.delete(ID) }

        job.cancel()
        written.complete(WriteResult.Done)
        job.join()
        val result = draft.state.value.saved

        result shouldBeEqualTo null
    }

    @Test
    fun `GIVEN the storage fails WHEN the open route is deleted THEN it stays saved`() = runTest {
        val kept = SavedRoute(ID, NAME, ROUTE)
        draft.state.value = draft.state.value.copy(saved = kept)
        coEvery { routes.delete(ID) } returns WriteResult.StorageFailed

        val result = draft.delete(ID)

        result shouldBeEqualTo false
        draft.state.value.saved shouldBeEqualTo kept
    }

    @Test
    fun `GIVEN a route no longer kept WHEN deleted THEN it counts as deleted`() = runTest {
        coEvery { routes.delete(ID) } returns WriteResult.NotFound

        val result = draft.delete(ID)

        result shouldBeEqualTo true
    }

    @Test
    fun `GIVEN a route gone or a storage that failed WHEN opened THEN the one in the editor stays`() = runTest {
        val before = draft.state.value
        every { routes.routes } returnsMany listOf(flowOf(listOf(OTHER)), emptyFlow())

        val result = List(2) { draft.open(ID) }

        result shouldBeEqualTo listOf(false, false)
        draft.state.value shouldBeEqualTo before
    }

    @Tag("REQ-060")
    @Test
    fun `GIVEN another route started WHEN the flight screen asks for its route THEN it is the editor's now`() =
        runTest {
            draft.startNew()

            val result = draft.flightRoute.first()

            result shouldBeEqualTo FlightRoute(RouteEditing.newRoute(), name = null)
        }

    @Tag("REQ-060")
    @Test
    fun `GIVEN a named route in the editor WHEN the flight screen asks for its route THEN it has that name`() =
        runTest {
            val asked = draft.flightRoute

            val result = asked.first()

            result shouldBeEqualTo FlightRoute(ROUTE, NAME)
        }

    private companion object {
        val ID = RouteId(7)
        val OTHER_ID = RouteId(8)
        val NAME = checkNotNull(RouteName.of("North field"))
        val OTHER_NAME = checkNotNull(RouteName.of("South field"))
        val ROUTE: Route = RouteEditing.newRoute().copy(geofenceRadiusMetres = 300.0)
        val EDITED: Route = ROUTE.copy(geofenceRadiusMetres = 200.0)
        val OTHER = SavedRoute(OTHER_ID, OTHER_NAME, RouteEditing.newRoute().copy(geofenceRadiusMetres = 100.0))
        val OPENED_OTHER =
            MissionUiState(route = OTHER.route, name = OTHER_NAME, saved = OTHER, session = 1)
    }
}
