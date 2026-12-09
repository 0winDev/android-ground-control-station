package com.owindev.gcs.data.route.db

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Relation

@Entity(tableName = "routes")
internal data class RouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    @ColumnInfo(name = "geofence_radius_m") val geofenceRadiusMetres: Double,
)

/** One item of a route at its position [seq]; the columns a kind does not use stay null. */
@Entity(tableName = "route_items", primaryKeys = ["route_id", "seq"])
internal data class RouteItemEntity(
    @ColumnInfo(name = "route_id") val routeId: Long,
    val seq: Int,
    val kind: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    @ColumnInfo(name = "altitude_m") val altitudeMetres: Double? = null,
    @ColumnInfo(name = "hold_s") val holdSeconds: Double? = null,
)

/** A route row and its items, in no particular order: whoever reads them sorts and checks [RouteItemEntity.seq]. */
internal data class RouteWithItems(
    @Embedded val route: RouteEntity,
    @Relation(parentColumns = ["id"], entityColumns = ["route_id"]) val items: List<RouteItemEntity>,
)
