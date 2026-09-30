package com.decouvertes.decoviews.di

import com.decouvertes.decoviews.repository.VideoRepository
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object VideoModule {
    @Provides
    @Singleton
    fun provideVideoRepository(): VideoRepository {
        return VideoRepository()
    }
}