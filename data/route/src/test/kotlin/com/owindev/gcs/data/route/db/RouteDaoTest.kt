package com.owindev.gcs.data.route.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("REQ-059")
class RouteDaoTest {

    private lateinit var dao: InMemoryRouteDao

    @BeforeEach
    fun setUp() {
        dao = InMemoryRouteDao()
    }

    @Test
    fun `GIVEN items carrying another route id WHEN inserting a route THEN they are stored under the new id`() =
        runTest {
            val items = listOf(item(routeId = OTHER_ID, seq = 0), item(routeId = OTHER_ID, seq = 1))

            val result = dao.insert(route(id = OTHER_ID), items)

            dao.items shouldBeEqualTo listOf(item(routeId = result, seq = 0), item(routeId = result, seq = 1))
        }

    @Test
    fun `GIVEN no stored route WHEN replacing it THEN it answers false and writes no item`() = runTest {
        val items = listOf(item(routeId = OTHER_ID, seq = 0))

        val result = dao.replace(route(id = OTHER_ID), items)

        result shouldBeEqualTo false
        dao.items shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN a stored route WHEN replacing it THEN only the new items remain`() = runTest {
        val id = dao.insert(route(), listOf(item(seq = 0), item(seq = 1), item(seq = 2)))

        val result = dao.replace(route(id = id, name = NEW_NAME), listOf(item(routeId = OTHER_ID, seq = 0)))

        result shouldBeEqualTo true
        dao.routes shouldBeEqualTo listOf(route(id = id, name = NEW_NAME))
        dao.items shouldBeEqualTo listOf(item(routeId = id, seq = 0))
    }

    @Test
    fun `GIVEN a stored route WHEN deleting it THEN it answers true and its items are gone`() = runTest {
        val id = dao.insert(route(), listOf(item(seq = 0)))

        val result = dao.delete(id)

        result shouldBeEqualTo true
        dao.routes shouldBeEqualTo emptyList()
        dao.items shouldBeEqualTo emptyList()
    }

    @Test
    fun `GIVEN no stored route WHEN deleting it THEN it answers false`() = runTest {
        val id = OTHER_ID

        val result = dao.delete(id)

        result shouldBeEqualTo false
    }

    private class InMemoryRouteDao : RouteDao() {

        val routes = mutableListOf<RouteEntity>()
        val items = mutableListOf<RouteItemEntity>()
        private var nextId = 1L

        override fun observeAll(): Flow<List<RouteWithItems>> = emptyFlow()

        override suspend fun find(id: Long): RouteWithItems? = null

        override suspend fun insertRoute(route: RouteEntity): Long {
            val id = nextId++
            routes += route.copy(id = id)
            return id
        }

        override suspend fun insertItems(items: List<RouteItemEntity>) {
            this.items += items
        }

        override suspend fun updateRoute(route: RouteEntity): Int {
            val index = routes.indexOfFirst { it.id == route.id }
            if (index < 0) return 0
            routes[index] = route
            return 1
        }

        override suspend fun deleteItems(routeId: Long) {
            items.removeAll { it.routeId == routeId }
        }

        override suspend fun deleteRoute(id: Long): Int = if (routes.removeAll { it.id == id }) 1 else 0
    }

    private companion object {
        const val OTHER_ID = 42L
        const val NAME = "Field north"
        const val NEW_NAME = "Field south"
        const val RADIUS = 300.0
        const val KIND = "TAKE_OFF"
        const val ALTITUDE = 30.0

        fun route(id: Long = 0, name: String = NAME) = RouteEntity(
            id = id,
            name = name,
            geofenceRadiusMetres = RADIUS,
        )

        fun item(routeId: Long = 0, seq: Int) = RouteItemEntity(
            routeId = routeId,
            seq = seq,
            kind = KIND,
            altitudeMetres = ALTITUDE,
        )
    }
}
