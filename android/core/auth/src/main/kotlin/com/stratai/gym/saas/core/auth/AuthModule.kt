package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.network.session.TokenProvider
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Binds the Clerk-backed implementations of the auth contracts. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AuthModule {
    @Binds
    abstract fun authFacade(impl: ClerkAuthFacade): AuthFacade

    @Binds
    abstract fun tokenProvider(impl: ClerkTokenProvider): TokenProvider

    @Binds
    abstract fun accountApi(impl: RetrofitAccountApi): AccountApi

    @Binds
    abstract fun registrationApi(impl: RetrofitRegistrationApi): RegistrationApi

    companion object {
        @Provides
        @Singleton
        @ProcessScope
        fun processScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }
}
