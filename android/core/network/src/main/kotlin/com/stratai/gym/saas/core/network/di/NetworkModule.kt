package com.stratai.gym.saas.core.network.di

import com.stratai.gym.saas.core.network.api.BodyApi
import com.stratai.gym.saas.core.network.api.CatalogApi
import com.stratai.gym.saas.core.network.api.IdentityApi
import com.stratai.gym.saas.core.network.api.MediaApi
import com.stratai.gym.saas.core.network.api.ProgramsApi
import com.stratai.gym.saas.core.network.api.TrainingApi
import com.stratai.gym.saas.core.network.api.infrastructure.ApiClient
import com.stratai.gym.saas.core.network.api.infrastructure.Serializer
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.SessionInterceptor
import com.stratai.gym.saas.core.network.session.TokenProvider
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory

/**
 * Wires the generated client. The app supplies `@Named("apiBaseUrl")` and, from `:core:auth`, the [TokenProvider].
 * The client is always built from our own [OkHttpClient]: the generated default logs request and response bodies.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    @Provides
    @Singleton
    fun provideOkHttpClient(tokenProvider: TokenProvider, sessionEvents: SessionEvents, @Named("apiBaseUrl") baseUrl: String): OkHttpClient =
        okHttpClient(tokenProvider, sessionEvents, baseUrl.toHttpUrl().encodedPath)

    /** The client for an API served from [basePath] (the encoded path of the base URL); tests use the root default. */
    fun okHttpClient(tokenProvider: TokenProvider, sessionEvents: SessionEvents, basePath: String = ""): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(SessionInterceptor(tokenProvider, sessionEvents, basePath = basePath)).build()

    @Provides
    @Singleton
    fun apiClient(@Named("apiBaseUrl") baseUrl: String, client: OkHttpClient): ApiClient =
        ApiClient(
            baseUrl = baseUrl,
            okHttpClientBuilder = client.newBuilder(),
            converterFactories = listOf(
                WireEnumConverterFactory,
                ScalarsConverterFactory.create(),
                Serializer.kotlinxSerializationJson.asConverterFactory("application/json".toMediaType()),
            ),
        )

    /**
     * Talks to the storage host with signed URLs, so it has no session interceptor: the session token must never
     * reach another host. It has no logging either, and long timeouts for photos on a slow connection.
     */
    @Provides
    @Singleton
    @Named("upload")
    fun uploadClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    /** The registration call with its answer left raw, so a success never depends on how the body decodes. */
    @Provides
    fun registrationService(apiClient: ApiClient): RegistrationService = apiClient.createService(RegistrationService::class.java)

    @Provides
    fun identityApi(apiClient: ApiClient): IdentityApi = apiClient.createService(IdentityApi::class.java)

    @Provides
    fun trainingApi(apiClient: ApiClient): TrainingApi = apiClient.createService(TrainingApi::class.java)

    @Provides
    fun programsApi(apiClient: ApiClient): ProgramsApi = apiClient.createService(ProgramsApi::class.java)

    @Provides
    fun catalogApi(apiClient: ApiClient): CatalogApi = apiClient.createService(CatalogApi::class.java)

    @Provides
    fun bodyApi(apiClient: ApiClient): BodyApi = apiClient.createService(BodyApi::class.java)

    @Provides
    fun mediaApi(apiClient: ApiClient): MediaApi = apiClient.createService(MediaApi::class.java)
}
