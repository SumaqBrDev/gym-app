package com.stratai.gym.saas

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.stratai.gym.saas.core.auth.AppSession
import com.stratai.gym.saas.core.auth.SessionManager
import com.stratai.gym.saas.core.designsystem.GymTheme
import com.stratai.gym.saas.core.i18n.AppLocale
import com.stratai.gym.saas.ui.AppRoot
import com.stratai.gym.saas.ui.ConfigErrorScreen
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

/** Single activity. AppCompat is required for per-app locales before Android 13. */
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject
    lateinit var sessionManager: SessionManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GymTheme {
                if (BuildConfig.CLERK_PUBLISHABLE_KEY.isBlank()) {
                    ConfigErrorScreen()
                } else {
                    val session by sessionManager.state.collectAsStateWithLifecycle()
                    (session as? AppSession.Ready)?.let { ready ->
                        LaunchedEffect(ready.profile.locale) { AppLocale.apply(ready.profile.locale) }
                    }
                    val recheckState by sessionManager.recheckState.collectAsStateWithLifecycle()
                    AppRoot(
                        session = session,
                        recheckState = recheckState,
                        onSignOut = { lifecycleScope.launch { sessionManager.signOut() } },
                        onRetry = sessionManager::retry,
                        onRecheck = sessionManager::recheck,
                    )
                }
            }
        }
    }
}
