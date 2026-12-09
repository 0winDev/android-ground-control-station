package com.owindev.gcs.data.route

import android.util.Log
import androidx.sqlite.SQLiteException
import app.cash.turbine.Event
import app.cash.turbine.test
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.RouteItem
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.WriteResult
import com.owindev.gcs.core.testing.coVerifyOnce
import com.owindev.gcs.data.route.db.RouteDao
import com.owindev.gcs.data.route.db.RouteWithItems
import com.owindev.gcs.data.route.db.itemRows
import com.owindev.gcs.data.route.db.routeRow
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-059")
class DefaultSavedRouteRepositoryTest {

    private val dao: RouteDao = mockk()

    private lateinit var repository: DefaultSavedRouteRepository

    @BeforeEach
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any()) } returns 0
        every { Log.e(any(), any(), any()) } returns 0
        repository = DefaultSavedRouteRepository(dao)
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    @Test
    fun `GIVEN the storage accepts it WHEN saving a route THEN it answers the new id`() = runTest {
        coEvery { dao.insert(any(), any()) } returns ID

        val result = repository.save(NAME, ROUTE)

        result shouldBeEqualTo SaveResult.Saved(RouteId(ID))
        coVerifyOnce {
            dao.insert(routeRow(NAME, ROUTE), itemRows(ROUTE))
        }
    }

    @Test
    fun `GIVEN the storage fails WHEN saving a route THEN it answers a storage failure`() = runTest {
        coEvery { dao.insert(any(), any()) } throws failure()

        val result = repository.save(NAME, ROUTE)

        result shouldBeEqualTo SaveResult.StorageFailed
    }

    @Test
    fun `GIVEN a kept route WHEN replacing it THEN it is done`() = runTest {
        coEvery { dao.replace(any(), any()) } returns true

        val result = repository.replace(RouteId(ID), NAME, ROUTE)

        result shouldBeEqualTo WriteResult.Done
        coVerifyOnce {
            dao.replace(routeRow(NAME, ROUTE, ID), itemRows(ROUTE))
        }
    }

    @Test
    fun `GIVEN no route kept as the id WHEN replacing it THEN it is not found`() = runTest {
        coEvery { dao.replace(any(), any()) } returns false

        val result = repository.replace(RouteId(ID), NAME, ROUTE)

        result shouldBeEqualTo WriteResult.NotFound
    }

    @Test
    fun `GIVEN the storage fails WHEN replacing a route THEN it answers a storage failure`() = runTest {
        coEvery { dao.replace(any(), any()) } throws failure()

        val result = repository.replace(RouteId(ID), NAME, ROUTE)

        result shouldBeEqualTo WriteResult.StorageFailed
    }

    @Test
    fun `GIVEN a kept route WHEN deleting it THEN it is done`() = runTest {
        coEvery { dao.delete(ID) } returns true

        val result = repository.delete(RouteId(ID))

        result shouldBeEqualTo WriteResult.Done
    }

    @Test
    fun `GIVEN no route kept as the id WHEN deleting it THEN it is not found`() = runTest {
        coEvery { dao.delete(ID) } returns false

        val result = repository.delete(RouteId(ID))

        result shouldBeEqualTo WriteResult.NotFound
    }

    @Test
    fun `GIVEN the storage fails WHEN deleting a route THEN it answers a storage failure`() = runTest {
        coEvery { dao.delete(ID) } throws failure()

        val result = repository.delete(RouteId(ID))

        result shouldBeEqualTo WriteResult.StorageFailed
    }

    @Test
    fun `GIVEN a readable and an unreadable route WHEN reading the routes THEN only the readable one comes`() =
        runTest {
            val unreadable = stored(OTHER_ID).let { row -> row.copy(items = row.items.map { it.copy(kind = UNKNOWN) }) }
            every { dao.observeAll() } returns flowOf(listOf(stored(ID), unreadable))

            repository.routes.test {
                val result = awaitItem()

                result shouldBeEqualTo listOf(SavedRoute(RouteId(ID), NAME, ROUTE))
                awaitComplete()
            }
        }

    @Test
    fun `GIVEN the storage fails while reading WHEN reading the routes THEN the flow completes without an error`() =
        runTest {
            every { dao.observeAll() } returns flow { throw failure() }

            repository.routes.test {
                val result = awaitEvent()

                result shouldBeEqualTo Event.Complete
            }
        }

    private companion object {
        const val ID = 7L
        const val OTHER_ID = 8L
        const val UNKNOWN = "SPLINE_WAYPOINT"
        val NAME = RouteName.of("Field north")!!
        val ROUTE = Route(
            items = listOf(
                RouteItem.TakeOff(altitudeMetres = 10.0),
                RouteItem.Waypoint(
                    latitude = 40.4167754,
                    longitude = -3.7037902,
                    altitudeMetres = 20.0,
                    holdSeconds = 0.0,
                ),
                RouteItem.ReturnToLaunch,
            ),
        )

        fun stored(id: Long) = RouteWithItems(
            route = routeRow(NAME, ROUTE, id),
            items = itemRows(ROUTE).map { it.copy(routeId = id) },
        )

        fun failure(): SQLiteException = mockk()
    }
}
