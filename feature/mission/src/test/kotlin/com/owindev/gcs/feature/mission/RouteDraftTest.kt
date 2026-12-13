package com.owindev.gcs.feature.mission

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
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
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

    private companion object {
        val ID = RouteId(7)
        val OTHER_ID = RouteId(8)
        val NAME = checkNotNull(RouteName.of("North field"))
        val OTHER_NAME = checkNotNull(RouteName.of("South field"))
        val ROUTE: Route = RouteEditing.newRoute().copy(geofenceRadiusMetres = 300.0)
        val EDITED: Route = ROUTE.copy(geofenceRadiusMetres = 200.0)
    }
}
