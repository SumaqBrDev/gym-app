package com.stratai.gym.saas

import android.app.Application
import com.stratai.gym.saas.core.auth.ClerkBootstrap
import com.stratai.gym.saas.core.auth.SessionManager
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

/** Application entry point; hosts the Hilt component and starts the session before any screen or API call. */
@HiltAndroidApp
class GymApplication : Application() {
    @Inject
    lateinit var sessionManager: SessionManager

    override fun onCreate() {
        super.onCreate()
        // A build without a key shows the configuration error screen instead of reaching the identity provider.
        if (BuildConfig.CLERK_PUBLISHABLE_KEY.isNotBlank()) {
            ClerkBootstrap.initialize(this, BuildConfig.CLERK_PUBLISHABLE_KEY)
            sessionManager.start()
        }
    }
}
