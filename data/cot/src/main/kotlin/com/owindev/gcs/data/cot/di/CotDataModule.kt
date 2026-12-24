package com.owindev.gcs.data.cot.di

import android.content.Context
import com.owindev.gcs.core.domain.cot.CotOutputRepository
import com.owindev.gcs.core.domain.cot.CotSettingsRepository
import com.owindev.gcs.core.domain.telemetry.StalenessRule
import com.owindev.gcs.core.domain.vehicle.ActiveVehicleReader
import com.owindev.gcs.core.domain.vehicle.LinkLossRule
import com.owindev.gcs.core.transport.UdpSender
import com.owindev.gcs.data.cot.CotEncoder
import com.owindev.gcs.data.cot.CotOutput
import com.owindev.gcs.data.cot.CotPositionRule
import com.owindev.gcs.data.cot.CotPreferences
import com.owindev.gcs.data.cot.CotSender
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

@Module
@InstallIn(SingletonComponent::class)
abstract class CotDataModule {

    @Binds
    internal abstract fun bindCotOutput(impl: CotSender): CotOutput

    @Binds
    internal abstract fun bindCotOutputRepository(impl: CotSender): CotOutputRepository

    @Binds
    internal abstract fun bindCotSettingsRepository(impl: CotPreferences): CotSettingsRepository

    companion object {

        @Provides
        @Singleton
        internal fun provideCotPreferences(@ApplicationContext context: Context): CotPreferences =
            CotPreferences(context.getSharedPreferences(CotPreferences.FILE, Context.MODE_PRIVATE), Dispatchers.IO)

        @Provides
        @Singleton
        internal fun provideCotSender(
            preferences: CotPreferences,
            vehicle: ActiveVehicleReader,
            linkLoss: LinkLossRule,
            staleness: StalenessRule,
        ): CotSender = CotSender(
            settings = preferences,
            vehicle = vehicle,
            rule = CotPositionRule(linkLoss, staleness),
            encoder = CotEncoder(preferences.installation),
            sender = UdpSender(),
            clock = Clock.systemUTC(),
            ioDispatcher = Dispatchers.IO,
        )
    }
}
