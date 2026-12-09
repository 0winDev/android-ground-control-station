package com.owindev.gcs.data.route.db

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.AndroidSQLiteDriver

@Database(entities = [RouteEntity::class, RouteItemEntity::class], version = 1, exportSchema = true)
internal abstract class RouteDatabase : RoomDatabase() {

    abstract fun routeDao(): RouteDao

    companion object {

        /** In the app's private databases folder; the backup rules exclude it and its -wal, -shm and .lck files. */
        const val FILE_NAME = "routes.db"

        /** The Android SQLite of the device: no native library in the APK (ADR 0011). */
        fun build(context: Context, fileName: String = FILE_NAME): RouteDatabase =
            Room.databaseBuilder<RouteDatabase>(context, fileName)
                .setDriver(AndroidSQLiteDriver())
                .build()
    }
}
