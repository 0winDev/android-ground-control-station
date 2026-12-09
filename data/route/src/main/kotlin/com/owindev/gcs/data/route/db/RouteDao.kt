package com.owindev.gcs.data.route.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import kotlinx.coroutines.flow.Flow

/**
 * A route and its items change together, in one transaction. Items are deleted explicitly: SQLite enforces foreign keys
 * only on a connection that turned them on, and Room 3 turns them on on none (ADR 0011).
 */
@Dao
internal abstract class RouteDao {

    @Transaction
    @Query("SELECT * FROM routes ORDER BY id")
    abstract fun observeAll(): Flow<List<RouteWithItems>>

    @Transaction
    @Query("SELECT * FROM routes WHERE id = :id")
    abstract suspend fun find(id: Long): RouteWithItems?

    /** Stores a new route; the items' route id is replaced by the one given to the route. Returns that id. */
    @Transaction
    open suspend fun insert(route: RouteEntity, items: List<RouteItemEntity>): Long {
        val id = insertRoute(route.copy(id = 0))
        insertItems(items.map { it.copy(routeId = id) })
        return id
    }

    /** Rewrites the route [RouteEntity.id] and all its items; false, and nothing written, when it does not exist. */
    @Transaction
    open suspend fun replace(route: RouteEntity, items: List<RouteItemEntity>): Boolean {
        if (updateRoute(route) == 0) return false
        deleteItems(route.id)
        insertItems(items.map { it.copy(routeId = route.id) })
        return true
    }

    /** Deletes a route and its items; false when it does not exist. */
    @Transaction
    open suspend fun delete(id: Long): Boolean {
        deleteItems(id)
        return deleteRoute(id) > 0
    }

    @Insert
    abstract suspend fun insertRoute(route: RouteEntity): Long

    @Insert
    abstract suspend fun insertItems(items: List<RouteItemEntity>)

    @Update
    abstract suspend fun updateRoute(route: RouteEntity): Int

    @Query("DELETE FROM route_items WHERE route_id = :routeId")
    abstract suspend fun deleteItems(routeId: Long)

    @Query("DELETE FROM routes WHERE id = :id")
    abstract suspend fun deleteRoute(id: Long): Int
}
