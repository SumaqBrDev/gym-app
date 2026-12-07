package com.stratai.gym.saas.di

import com.stratai.gym.saas.BuildConfig
import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.auth.SessionManager
import com.stratai.gym.saas.core.data.ActiveProgramHint
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.ProfileRefresh
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.ui.CoilImageCacheCleaner
import com.stratai.gym.saas.ui.ImageCacheCleaner
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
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

    /** The training screens only exist for a signed-in member; any other session has no member id. */
    @Provides
    fun currentMember(sessionManager: SessionManager): CurrentMember = CurrentMember {
        (sessionManager.state.value as? AppSession.Ready)?.profile?.takeIf { it.role == Role.MEMBER }?.userId
    }

    @Provides
    fun imageCacheCleaner(@ApplicationContext context: Context): ImageCacheCleaner = CoilImageCacheCleaner(context)

    /** The program `/me` reported for the signed-in member; only a member session has one. */
    @Provides
    fun activeProgramHint(sessionManager: SessionManager): ActiveProgramHint = ActiveProgramHint {
        (sessionManager.state.value as? AppSession.Ready)?.profile?.takeIf { it.role == Role.MEMBER }?.activeProgramId
    }

    /** Lets the programs screens ask the session to read `/me` again once the member changed their active program. */
    @Provides
    fun profileRefresh(sessionManager: SessionManager): ProfileRefresh = ProfileRefresh { sessionManager.refreshProfile() }
}
