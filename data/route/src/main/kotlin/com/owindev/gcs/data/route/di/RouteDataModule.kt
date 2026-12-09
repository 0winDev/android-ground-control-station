package com.owindev.gcs.data.route.di

import android.content.Context
import com.owindev.gcs.core.domain.route.saved.SavedRouteRepository
import com.owindev.gcs.data.route.DefaultSavedRouteRepository
import com.owindev.gcs.data.route.db.RouteDao
import com.owindev.gcs.data.route.db.RouteDatabase
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal abstract class RouteDataModule {

    @Binds
    abstract fun bindSavedRouteRepository(impl: DefaultSavedRouteRepository): SavedRouteRepository

    companion object {

        /** One database for the process: Room keeps its own connection pool and invalidation per instance. */
        @Provides
        @Singleton
        fun provideRouteDatabase(@ApplicationContext context: Context): RouteDatabase = RouteDatabase.build(context)

        @Provides
        fun provideRouteDao(database: RouteDatabase): RouteDao = database.routeDao()
    }
}
