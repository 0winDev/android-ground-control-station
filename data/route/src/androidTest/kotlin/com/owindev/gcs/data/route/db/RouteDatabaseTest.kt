package com.owindev.gcs.data.route.db

import android.content.Context
import androidx.room3.useReaderConnection
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.amshove.kluent.shouldBeEqualTo
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * [RouteDao] on the device's SQLite (REQ-059). Names use underscores: DEX before API 30 (minSdk 26) refuses spaces in
 * method names.
 */
class RouteDatabaseTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private lateinit var database: RouteDatabase

    @Before
    fun setUp() {
        context.deleteDatabase(TEST_FILE)
        database = RouteDatabase.build(context, TEST_FILE)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(TEST_FILE)
    }

    @Test
    fun `GIVEN_a_route_with_items_WHEN_reading_it_back_THEN_every_value_is_the_one_stored`() = runTest {
        val id = database.routeDao().insert(route(), waypoints(count = 3))

        val result = database.routeDao().find(id)

        result shouldBeEqualTo RouteWithItems(route(id = id), waypoints(count = 3, routeId = id))
    }

    @Test
    fun `GIVEN_a_stored_route_WHEN_replacing_it_THEN_its_old_items_are_gone`() = runTest {
        val id = database.routeDao().insert(route(), waypoints(count = 3))

        val result = database.routeDao().replace(route(id = id, name = NEW_NAME), waypoints(count = 1))

        result shouldBeEqualTo true
        database.routeDao().find(id) shouldBeEqualTo
            RouteWithItems(route(id = id, name = NEW_NAME), waypoints(count = 1, routeId = id))
    }

    @Test
    fun `GIVEN_no_stored_route_WHEN_replacing_it_THEN_nothing_is_written`() = runTest {
        val missing = MISSING_ID

        val result = database.routeDao().replace(route(id = missing), waypoints(count = 2))

        result shouldBeEqualTo false
        itemRows() shouldBeEqualTo 0L
    }

    @Test
    fun `GIVEN_two_stored_routes_WHEN_deleting_one_THEN_only_the_other_and_its_items_remain`() = runTest {
        val deleted = database.routeDao().insert(route(), waypoints(count = 2))
        val kept = database.routeDao().insert(route(name = NEW_NAME), waypoints(count = 1))

        val result = database.routeDao().delete(deleted)

        result shouldBeEqualTo true
        database.routeDao().observeAll().first() shouldBeEqualTo
            listOf(RouteWithItems(route(id = kept, name = NEW_NAME), waypoints(count = 1, routeId = kept)))
        itemRows() shouldBeEqualTo 1L
    }

    @Test
    fun `GIVEN_a_stored_route_WHEN_the_database_is_closed_and_opened_again_THEN_the_route_is_still_there`() = runTest {
        val id = database.routeDao().insert(route(), waypoints(count = 2))
        database.close()

        database = RouteDatabase.build(context, TEST_FILE)
        val result = database.routeDao().find(id)

        result shouldBeEqualTo RouteWithItems(route(id = id), waypoints(count = 2, routeId = id))
    }

    private suspend fun itemRows(): Long = database.useReaderConnection { transactor ->
        transactor.usePrepared("SELECT COUNT(*) FROM route_items") { statement ->
            statement.step()
            statement.getLong(0)
        }
    }

    private companion object {
        const val TEST_FILE = "routes-test.db"
        const val MISSING_ID = 99L
        const val NAME = "Field north"
        const val NEW_NAME = "Field south"
        const val RADIUS = 300.0
        const val KIND = "WAYPOINT"
        const val LATITUDE = 40.4167754
        const val LONGITUDE = -3.7037902
        const val ALTITUDE = 30.0
        const val HOLD = 2.5
        const val STEP = 0.0001

        fun route(id: Long = 0, name: String = NAME) = RouteEntity(
            id = id,
            name = name,
            geofenceRadiusMetres = RADIUS,
        )

        fun waypoints(count: Int, routeId: Long = 0) = List(count) { seq ->
            RouteItemEntity(
                routeId = routeId,
                seq = seq,
                kind = KIND,
                latitude = LATITUDE + seq * STEP,
                longitude = LONGITUDE - seq * STEP,
                altitudeMetres = ALTITUDE + seq,
                holdSeconds = HOLD,
            )
        }
    }
}
