package com.decouvertes.decoviews.di

import com.decouvertes.decoviews.telemetry.MavlinkParserWorker
import com.decouvertes.decoviews.telemetry.TelemetryRepository
import com.decouvertes.decoviews.logging.ProductionLogger
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object TelemetryModule {

    @Provides
    @Singleton
    fun provideTelemetryRepository(): TelemetryRepository {
        return TelemetryRepository()
    }

    @Provides
    @Singleton
    fun provideMavlinkParserWorker(
        repository: TelemetryRepository,
        usbSerialManager: com.decouvertes.decoviews.serial.UsbSerialManager,
        logger: ProductionLogger
    ): MavlinkParserWorker {
        return MavlinkParserWorker(repository, usbSerialManager, logger)
    }
}