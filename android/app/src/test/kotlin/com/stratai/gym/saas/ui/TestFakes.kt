package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.AccountApi
import com.stratai.gym.saas.core.auth.AuthFacade
import com.stratai.gym.saas.core.auth.AuthState
import com.stratai.gym.saas.core.auth.NewRegistration
import com.stratai.gym.saas.core.auth.PasswordChangeOutcome
import com.stratai.gym.saas.core.auth.Profile
import com.stratai.gym.saas.core.auth.RegistrationApi
import com.stratai.gym.saas.core.auth.RegistrationOutcome
import com.stratai.gym.saas.core.auth.SignInOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Runs `viewModelScope` work eagerly on the test thread. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(UnconfinedTestDispatcher())

    override fun finished(description: Description) = Dispatchers.resetMain()
}

class FakeAuth(var outcome: SignInOutcome = SignInOutcome.Success) : AuthFacade {
    override val state: Flow<AuthState> = MutableStateFlow(AuthState.SIGNED_IN)
    val signIns = mutableListOf<Pair<String, String>>()
    var signOuts = 0

    /** When set, [signIn] suspends until it completes, to observe the in-flight state. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun signIn(identifier: String, password: String): SignInOutcome {
        signIns += identifier to password
        gate?.await()
        return outcome
    }

    override suspend fun token(): String? = null

    override suspend fun signOut() {
        signOuts++
    }

    override fun reinitialize() = Unit
}

class FakeAccount(var outcome: PasswordChangeOutcome = PasswordChangeOutcome.Success) : AccountApi {
    val changes = mutableListOf<Pair<String, String>>()

    override suspend fun me(): Profile? = null

    override suspend fun changePassword(currentPassword: String, newPassword: String): PasswordChangeOutcome {
        changes += currentPassword to newPassword
        return outcome
    }
}

class FakeRegistration(var outcome: RegistrationOutcome = RegistrationOutcome.Registered) : RegistrationApi {
    val calls = mutableListOf<Pair<String, NewRegistration>>()

    /** When set, [register] suspends until it completes, to observe the in-flight state. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun register(idempotencyKey: String, registration: NewRegistration): RegistrationOutcome {
        calls += idempotencyKey to registration
        gate?.await()
        return outcome
    }
}
