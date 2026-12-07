package com.stratai.gym.saas

import android.app.Application
import com.stratai.gym.saas.core.auth.ClerkBootstrap
import com.stratai.gym.saas.core.auth.ProcessScope
import com.stratai.gym.saas.core.auth.SessionManager
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.ui.seedFrom
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Application entry point; hosts the Hilt component and starts the session before any screen or API call. */
@HiltAndroidApp
class GymApplication : Application() {
    @Inject
    lateinit var sessionManager: SessionManager

    @Inject
    lateinit var membershipStatus: MembershipStatus

    @Inject
    @ProcessScope
    lateinit var scope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        // A build without a key shows the configuration error screen instead of reaching the identity provider.
        if (BuildConfig.CLERK_PUBLISHABLE_KEY.isNotBlank()) {
            ClerkBootstrap.initialize(this, BuildConfig.CLERK_PUBLISHABLE_KEY)
            sessionManager.start()
            scope.launch { sessionManager.state.collect { membershipStatus.seedFrom(it) } }
        }
    }
}
