package com.owindev.gcs.data.route

import android.util.Log
import androidx.sqlite.SQLiteException
import com.owindev.gcs.core.domain.route.Route
import com.owindev.gcs.core.domain.route.saved.RouteId
import com.owindev.gcs.core.domain.route.saved.RouteName
import com.owindev.gcs.core.domain.route.saved.SaveResult
import com.owindev.gcs.core.domain.route.saved.SavedRoute
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.core.domain.route.saved.WriteResult
import com.owindev.gcs.data.route.db.RouteDao
import com.owindev.gcs.data.route.db.RouteWithItems
import com.owindev.gcs.data.route.db.itemRows
import com.owindev.gcs.data.route.db.routeRow
import com.owindev.gcs.data.route.db.toSavedRoute
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Routes in Room (ADR 0011). Logs a route's id, never its name: the operator picked it. */
internal class DefaultSavedRouteRepository @Inject constructor(private val dao: RouteDao) : SavedRouteRepository {

    override val routes: Flow<List<SavedRoute>>
        get() = dao.observeAll()
            .map { rows -> rows.mapNotNull(::readable) }
            .catch { failure ->
                if (failure !is SQLiteException) throw failure
                Log.e(TAG, "Saved routes could not be read")
            }

    override suspend fun save(name: RouteName, route: Route): SaveResult = try {
        SaveResult.Saved(RouteId(dao.insert(routeRow(name, route), itemRows(route))))
    } catch (failure: SQLiteException) {
        Log.e(TAG, "A route could not be saved", failure)
        SaveResult.StorageFailed
    }

    override suspend fun replace(id: RouteId, name: RouteName, route: Route): WriteResult = write(id) {
        dao.replace(routeRow(name, route, id.value), itemRows(route))
    }

    override suspend fun delete(id: RouteId): WriteResult = write(id) { dao.delete(id.value) }

    private suspend fun write(id: RouteId, change: suspend () -> Boolean): WriteResult = try {
        if (change()) WriteResult.Done else WriteResult.NotFound
    } catch (failure: SQLiteException) {
        Log.e(TAG, "Route ${id.value} could not be written", failure)
        WriteResult.StorageFailed
    }

    private fun readable(row: RouteWithItems): SavedRoute? =
        row.toSavedRoute() ?: null.also { Log.w(TAG, "Route ${row.route.id} cannot be read whole; left out") }

    private companion object {
        const val TAG = "SavedRoutes"
    }
}
