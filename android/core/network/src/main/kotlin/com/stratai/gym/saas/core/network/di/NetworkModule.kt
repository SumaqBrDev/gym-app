package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.IdentityApi
import com.stratai.gym.saas.core.network.api.ProgramsApi
import com.stratai.gym.saas.core.network.api.TrainingApi
import com.stratai.gym.saas.core.network.api.infrastructure.ApiClient
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.SessionInterceptor
import com.stratai.gym.saas.core.network.session.TokenProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * Wires the generated client. The app supplies `@Named("apiBaseUrl")` and, from `:core:auth`, the [TokenProvider].
 * The client is always built from our own [OkHttpClient]: the generated default logs request and response bodies.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun okHttpClient(tokenProvider: TokenProvider, sessionEvents: SessionEvents): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(SessionInterceptor(tokenProvider, sessionEvents)).build()

    @Provides
    @Singleton
    fun apiClient(@Named("apiBaseUrl") baseUrl: String, client: OkHttpClient): ApiClient =
        ApiClient(baseUrl = baseUrl, okHttpClientBuilder = client.newBuilder())

    @Provides
    fun identityApi(apiClient: ApiClient): IdentityApi = apiClient.createService(IdentityApi::class.java)

    @Provides
    fun trainingApi(apiClient: ApiClient): TrainingApi = apiClient.createService(TrainingApi::class.java)

    @Provides
    fun programsApi(apiClient: ApiClient): ProgramsApi = apiClient.createService(ProgramsApi::class.java)
}
