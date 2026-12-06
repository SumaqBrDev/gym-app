package com.stratai.gym.saas.di

import com.stratai.gym.saas.BuildConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named

/** App-level configuration consumed by the core modules. */
@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Named("apiBaseUrl")
    fun apiBaseUrl(): String = BuildConfig.API_BASE_URL

    @Provides
    @Named("posthogApiKey")
    fun posthogApiKey(): String = BuildConfig.POSTHOG_API_KEY

    @Provides
    @Named("posthogHost")
    fun posthogHost(): String = BuildConfig.POSTHOG_HOST
}
