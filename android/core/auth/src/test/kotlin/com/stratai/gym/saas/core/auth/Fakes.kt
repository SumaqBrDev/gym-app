package com.stratai.gym.saas.core.auth

import com.stratai.gym.saas.core.analytics.Analytics
import com.stratai.gym.saas.core.network.api.model.Role
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeAuthFacade(
    initial: AuthState = AuthState.SIGNED_IN,
    private val token: String? = "jwt",
    var signInOutcome: SignInOutcome = SignInOutcome.Success,
) : AuthFacade {
    val authState = MutableStateFlow(initial)
    override val state: Flow<AuthState> = authState
    var tokenThread: String = ""
    var signOutCalls = 0
    var reinitializeCalls = 0
    val signIns = mutableListOf<Pair<String, String>>()

    override suspend fun signIn(identifier: String, password: String): SignInOutcome {
        signIns += identifier to password
        return signInOutcome
    }

    override suspend fun token(): String? {
        tokenThread = Thread.currentThread().name
        return token
    }

    override suspend fun signOut() {
        signOutCalls++
        authState.value = AuthState.SIGNED_OUT
    }

    override fun reinitialize() {
        reinitializeCalls++
        authState.value = AuthState.SIGNED_OUT
    }
}

class FakeAccountApi(
    var profile: Profile? = profile(),
    var passwordOutcome: PasswordChangeOutcome = PasswordChangeOutcome.Success,
) : AccountApi {
    var meCalls = 0
    var onMe: () -> Unit = {}
    val passwordChanges = mutableListOf<Pair<String, String>>()

    override suspend fun me(): Profile? {
        meCalls++
        onMe()
        return profile
    }

    override suspend fun changePassword(currentPassword: String, newPassword: String): PasswordChangeOutcome {
        passwordChanges += currentPassword to newPassword
        return passwordOutcome
    }
}

class FakeAnalytics : Analytics {
    val identified = mutableListOf<Pair<String, String?>>()
    var resets = 0

    override fun identify(userId: String, gymId: String?) {
        identified += userId to gymId
    }

    override fun reset() {
        resets++
    }
}

fun profile(
    role: Role = Role.MEMBER,
    mustChangePassword: Boolean = false,
    locale: String = "es",
) = Profile(
    userId = "user-1",
    role = role,
    locale = locale,
    gymId = "gym-1",
    gymName = "Fit Club",
    logoMediaId = "logo-1",
    logoUrl = "https://cdn.example.test/logo?sig=1",
    mustChangePassword = mustChangePassword,
)
