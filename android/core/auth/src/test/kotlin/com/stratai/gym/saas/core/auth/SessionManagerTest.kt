package com.stratai.gym.saas.core.auth

import app.cash.turbine.test
import com.stratai.gym.saas.core.network.api.model.Role
import com.stratai.gym.saas.core.network.session.BlockReason
import com.stratai.gym.saas.core.network.session.SessionEvent
import com.stratai.gym.saas.core.network.session.SessionEvents
import com.stratai.gym.saas.core.network.session.SessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionManagerTest {
    private val auth = FakeAuthFacade()
    private val account = FakeAccountApi()
    private val events = SessionEvents()
    private val analytics = FakeAnalytics()

    private fun TestScope.manager() = SessionManager(auth, account, events, analytics, backgroundScope).also { it.start() }

    @Test
    fun `stays starting until the auth SDK is ready`() = runTest(UnconfinedTestDispatcher()) {
        auth.authState.value = AuthState.INITIALIZING

        manager().state.test {
            assertEquals(AppSession.Starting, awaitItem())
            auth.authState.value = AuthState.SIGNED_OUT
            assertEquals(AppSession.SignedOut, awaitItem())
        }
    }

    @Test
    fun `a signed in member is ready and identified with opaque ids only`() = runTest(UnconfinedTestDispatcher()) {
        manager().state.test {
            assertEquals(AppSession.Ready(profile()), expectMostRecentItem())
        }

        assertEquals(listOf("user-1" to "gym-1"), analytics.identified)
    }

    @Test
    fun `a trainer is ready too`() = runTest(UnconfinedTestDispatcher()) {
        account.profile = profile(role = Role.TRAINER)

        manager().state.test { assertEquals(AppSession.Ready(profile(Role.TRAINER)), expectMostRecentItem()) }
    }

    @Test
    fun `web only roles are sent to the web panel and not identified`() = runTest(UnconfinedTestDispatcher()) {
        listOf(Role.GYM_ADMIN, Role.SUPERADMIN).forEach { role ->
            account.profile = profile(role = role)
            val sessionManager = SessionManager(auth, account, events, analytics, backgroundScope).also { it.start() }

            assertEquals(AppSession.WebOnly(role), sessionManager.state.value)
        }
        assertEquals(emptyList<Pair<String, String?>>(), analytics.identified)
    }

    @Test
    fun `a pending password change flag routes to change password`() = runTest(UnconfinedTestDispatcher()) {
        account.profile = profile(mustChangePassword = true)

        assertEquals(AppSession.PasswordChange, manager().state.value)
        assertEquals(emptyList<Pair<String, String?>>(), analytics.identified)
    }

    @Test
    fun `a blocked session shows the blocked screen without calling me`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.GYM_EXPIRED))

        assertEquals(AppSession.Blocked(BlockReason.GYM_EXPIRED), manager().state.value)
        assertEquals(0, account.meCalls)
    }

    @Test
    fun `a blocking response that arrives after the session is ready replaces the screen`() = runTest(UnconfinedTestDispatcher()) {
        manager().state.test {
            assertEquals(AppSession.Ready(profile()), expectMostRecentItem())
            events.publish(SessionEvent.Blocked(BlockReason.USER_DISABLED))
            assertEquals(AppSession.Blocked(BlockReason.USER_DISABLED), awaitItem())
        }
    }

    @Test
    fun `a pending account is blocked and never identified in analytics`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL))

        assertEquals(AppSession.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL), manager().state.value)
        assertEquals(emptyList<Pair<String, String?>>(), analytics.identified)
    }

    @Test
    fun `recheck clears the block and reads me again so an approved member gets in`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL))
        val sessionManager = manager()
        assertEquals(AppSession.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL), sessionManager.state.value)

        sessionManager.recheck()

        assertEquals(AppSession.Ready(profile()), sessionManager.state.value)
        assertEquals(listOf("user-1" to "gym-1"), analytics.identified)
        assertEquals(SessionState.Active, events.state.value)
        assertEquals(RecheckState.IDLE, sessionManager.recheckState.value)
    }

    @Test
    fun `a pending member whose gym expired meanwhile lands on the gym block`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL))
        account.onMe = { events.publish(SessionEvent.Blocked(BlockReason.GYM_EXPIRED)) }
        account.profile = null
        val sessionManager = manager()

        sessionManager.recheck()

        assertEquals(AppSession.Blocked(BlockReason.GYM_EXPIRED), sessionManager.state.value)
        assertEquals(RecheckState.STILL_BLOCKED, sessionManager.recheckState.value)
    }

    @Test
    fun `a 403 published during a failed read shows the block without flashing a load error`() = runTest(UnconfinedTestDispatcher()) {
        account.onMe = { events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL)) }
        account.profile = null
        val seen = mutableListOf<AppSession>()
        val sessionManager = SessionManager(auth, account, events, analytics, backgroundScope)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { sessionManager.state.toList(seen) }

        sessionManager.start()

        assertEquals(AppSession.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL), sessionManager.state.value)
        assertTrue(seen.none { it == AppSession.LoadFailed })
    }

    @Test
    fun `a second check while one is running does not read me again`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL))
        val sessionManager = manager()
        account.onMe = { sessionManager.recheck() }

        sessionManager.recheck()

        assertEquals(1, account.meCalls)
    }

    @Test
    fun `recheck of a member who is still pending returns to the pending screen`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL))
        account.onMe = { events.publish(SessionEvent.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL)) }
        account.profile = null
        val sessionManager = manager()

        sessionManager.recheck()

        assertEquals(AppSession.Blocked(BlockReason.ACCOUNT_PENDING_APPROVAL), sessionManager.state.value)
        assertEquals(RecheckState.STILL_BLOCKED, sessionManager.recheckState.value)
        assertEquals(emptyList<Pair<String, String?>>(), analytics.identified)
    }

    @Test
    fun `the password change required signal routes to change password`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.PasswordChangeRequired)

        assertEquals(AppSession.PasswordChange, manager().state.value)
    }

    @Test
    fun `a rejected token signs the user out and shows sign in`() = runTest(UnconfinedTestDispatcher()) {
        events.publish(SessionEvent.Unauthenticated)

        assertEquals(AppSession.SignedOut, manager().state.value)
        assertEquals(1, auth.signOutCalls)
        assertEquals(SessionState.Active, events.state.value)
    }

    @Test
    fun `signing out resets analytics (idempotent) and clears the blocking state`() = runTest(UnconfinedTestDispatcher()) {
        val sessionManager = manager()
        events.publish(SessionEvent.Blocked(BlockReason.GYM_INACTIVE))

        sessionManager.signOut()

        assertEquals(AppSession.SignedOut, sessionManager.state.value)
        assertTrue(analytics.resets >= 1)
        assertEquals(SessionState.Active, events.state.value)
    }

    @Test
    fun `a failed me call shows a retryable error and retry recovers`() = runTest(UnconfinedTestDispatcher()) {
        account.profile = null

        val sessionManager = manager()
        assertEquals(AppSession.LoadFailed, sessionManager.state.value)

        account.profile = profile()
        sessionManager.retry()

        assertEquals(AppSession.Ready(profile()), sessionManager.state.value)
    }

    @Test
    fun `an initialization failure is retried by reinitializing the SDK`() = runTest(UnconfinedTestDispatcher()) {
        auth.authState.value = AuthState.FAILED
        val sessionManager = manager()
        assertEquals(AppSession.LoadFailed, sessionManager.state.value)

        sessionManager.retry()

        assertEquals(1, auth.reinitializeCalls)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class SessionManagerRefreshTest {
    private val account = FakeAccountApi()
    private val events = SessionEvents()
    private val analytics = FakeAnalytics()

    private class SharedAuth(private val delegate: FakeAuthFacade) : AuthFacade by delegate {
        val emissions = kotlinx.coroutines.flow.MutableSharedFlow<AuthState>(extraBufferCapacity = 8)
        override val state: kotlinx.coroutines.flow.Flow<AuthState> = emissions
    }

    @Test
    fun `a fresh manager that starts signed out resets analytics so a persisted identity cannot survive`() =
        runTest(UnconfinedTestDispatcher()) {
            val auth = FakeAuthFacade(initial = AuthState.SIGNED_OUT)

            SessionManager(auth, account, events, analytics, backgroundScope).start()

            assertEquals(1, analytics.resets)
        }

    @Test
    fun `the same signed in state emitted twice loads me once`() = runTest(UnconfinedTestDispatcher()) {
        val auth = SharedAuth(FakeAuthFacade())
        SessionManager(auth, account, events, analytics, backgroundScope).start()

        auth.emissions.emit(AuthState.SIGNED_IN)
        auth.emissions.emit(AuthState.SIGNED_IN)

        assertEquals(1, account.meCalls)
    }

    @Test
    fun `a failed refresh keeps the ready screen`() = runTest(UnconfinedTestDispatcher()) {
        val auth = FakeAuthFacade()
        val sessionManager = SessionManager(auth, account, events, analytics, backgroundScope).also { it.start() }
        assertEquals(AppSession.Ready(profile()), sessionManager.state.value)

        account.profile = null
        sessionManager.retry()

        assertEquals(AppSession.Ready(profile()), sessionManager.state.value)
    }

    @Test
    fun `a failed first load still shows the retry screen`() = runTest(UnconfinedTestDispatcher()) {
        account.profile = null

        val sessionManager = SessionManager(FakeAuthFacade(), account, events, analytics, backgroundScope).also { it.start() }

        assertEquals(AppSession.LoadFailed, sessionManager.state.value)
    }

    @Test
    fun `refreshing the profile reads me again and a failed read keeps the ready screen`() = runTest(UnconfinedTestDispatcher()) {
        val sessionManager = SessionManager(FakeAuthFacade(), account, events, analytics, backgroundScope).also { it.start() }
        val callsBefore = account.meCalls

        account.profile = profile().copy(activeProgramId = "program-2")
        sessionManager.refreshProfile()

        assertEquals(callsBefore + 1, account.meCalls)
        assertEquals("program-2", (sessionManager.state.value as AppSession.Ready).profile.activeProgramId)

        account.profile = null
        sessionManager.refreshProfile()

        assertEquals("program-2", (sessionManager.state.value as AppSession.Ready).profile.activeProgramId)
    }
}
