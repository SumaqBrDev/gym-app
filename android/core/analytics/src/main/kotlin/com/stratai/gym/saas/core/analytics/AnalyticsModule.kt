package com.stratai.gym.saas.core.analytics

import android.content.Context
import com.posthog.android.PostHogAndroid
import com.posthog.android.PostHogAndroidConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

/** Provides [Analytics]. The app supplies `@Named("posthogApiKey")` and `@Named("posthogHost")` from BuildConfig. */
@Module
@InstallIn(SingletonComponent::class)
object AnalyticsModule {
    @Provides
    @Singleton
    fun analytics(
        @ApplicationContext context: Context,
        @Named("posthogApiKey") apiKey: String,
        @Named("posthogHost") host: String,
    ): Analytics = select(apiKey) {
        PostHogAndroid.setup(context, config(apiKey, host))
        PostHogAnalytics()
    }

    /**
     * Only explicit identify/reset calls reach PostHog: no automatic screen, deep link, lifecycle, interaction or push
     * capture and no session replay, so no screen content or link data leaves the device.
     */
    internal fun config(apiKey: String, host: String): PostHogAndroidConfig = PostHogAndroidConfig(apiKey, host).apply {
        captureScreenViews = false
        captureDeepLinks = false
        captureApplicationLifecycleEvents = false
        sessionReplay = false
        captureElementInteractions = false
        captureRageClicks = false
        captureDeadClicks = false
        capturePushNotificationSubscriptions = false
        capturePushNotificationOpened = false
    }

    /** Returns [NoOpAnalytics] without touching the SDK when [apiKey] is blank, otherwise the result of [install]. */
    internal fun select(apiKey: String, install: () -> Analytics): Analytics =
        if (apiKey.isBlank()) NoOpAnalytics else install()
}
