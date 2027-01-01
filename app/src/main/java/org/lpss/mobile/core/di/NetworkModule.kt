package org.lpss.mobile.core.di

import org.lpss.mobile.data.LpssApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides fun api(): LpssApi = LpssApi
}
