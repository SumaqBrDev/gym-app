package com.stratai.gym.saas.ui

import app.cash.turbine.test
import com.stratai.gym.saas.core.auth.SignInOutcome
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SignInViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val auth = FakeAuth()
    private val viewModel = SignInViewModel(auth)

    private fun fill(gym: String = " FIT01 ", user: String = "Maria", password: String = "s3cret!") {
        viewModel.onGymCodeChange(gym)
        viewModel.onUsernameChange(user)
        viewModel.onPasswordChange(password)
    }

    @Test
    fun `submits the composed identifier and the password as typed`() {
        fill()

        viewModel.submit()

        assertEquals(listOf("fit01_maria" to "s3cret!"), auth.signIns)
    }

    @Test
    fun `clears the password as soon as it is submitted whatever the outcome`() {
        fill()
        auth.outcome = SignInOutcome.InvalidCredentials

        viewModel.submit()

        assertEquals("", viewModel.state.value.password)
        assertEquals("fit01", viewModel.state.value.gymCode.trim().lowercase())
    }

    @Test
    fun `a blank gym code or username shows a field error and calls nothing`() {
        fill(gym = "", user = "maria")

        viewModel.submit()

        assertEquals(SignInError.MISSING_FIELDS, viewModel.state.value.error)
        assertTrue(auth.signIns.isEmpty())
    }

    @Test
    fun `each failure maps to its own message and success shows none`() {
        listOf(
            SignInOutcome.InvalidCredentials to SignInError.INVALID,
            SignInOutcome.TooManyRequests to SignInError.TOO_MANY_REQUESTS,
            SignInOutcome.ContactAdministrator to SignInError.CONTACT_ADMINISTRATOR,
            SignInOutcome.Unavailable to SignInError.UNAVAILABLE,
            SignInOutcome.Success to null,
        ).forEach { (outcome, error) ->
            auth.outcome = outcome
            fill()
            viewModel.submit()
            assertEquals(outcome.toString(), error, viewModel.state.value.error)
        }
    }

    @Test
    fun `shows progress while signing in and ignores a second tap`() = kotlinx.coroutines.test.runTest {
        auth.gate = CompletableDeferred()
        fill()

        viewModel.state.test {
            awaitItem()
            viewModel.submit()
            viewModel.submit()
            assertTrue(expectMostRecentItem().loading)
            auth.gate!!.complete(Unit)
            assertEquals(false, awaitItem().loading)
        }
        assertEquals(1, auth.signIns.size)
    }

    @Test
    fun `typing after an error clears it`() {
        auth.outcome = SignInOutcome.InvalidCredentials
        fill()
        viewModel.submit()

        viewModel.onPasswordChange("x")

        assertNull(viewModel.state.value.error)
    }
}
