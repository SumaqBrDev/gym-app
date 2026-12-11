package com.stratai.gym.saas.ui

import app.cash.turbine.test
import com.stratai.gym.saas.core.auth.NewRegistration
import com.stratai.gym.saas.core.auth.RegistrationOutcome
import com.stratai.gym.saas.core.auth.SignInOutcome
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class RegisterViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val registration = FakeRegistration()
    private val auth = FakeAuth()
    private val viewModel = RegisterViewModel(registration, auth)
    private var keys = 0

    init {
        viewModel.newKey = { "key-${++keys}" }
    }

    private fun fill(gym: String = " FIT01 ", user: String = " Maria-01 ", name: String = "  Maria Lopez ", password: String = "s3cret-pass") {
        viewModel.onGymCodeChange(gym)
        viewModel.onUsernameChange(user)
        viewModel.onDisplayNameChange(name)
        viewModel.onPasswordChange(password)
    }

    @Test
    fun `201 sends the normalized fields with a fresh key and signs in with the composed identifier`() {
        fill()

        viewModel.submit()

        assertEquals(listOf("key-1" to NewRegistration("fit01", "maria-01", "Maria Lopez", "s3cret-pass")), registration.calls)
        assertEquals(listOf("fit01_maria-01" to "s3cret-pass"), auth.signIns)
        assertNull(viewModel.state.value.error)
        assertEquals("", viewModel.state.value.password)
    }

    @Test
    fun `a retry of the same attempt reuses the key`() {
        registration.outcome = RegistrationOutcome.Failed
        fill()

        viewModel.submit()
        viewModel.submit()

        assertEquals(listOf("key-1", "key-1"), registration.calls.map { it.first })
        assertTrue(auth.signIns.isEmpty())
    }

    @Test
    fun `changing the password keeps the key but changing any identity field replaces it`() {
        registration.outcome = RegistrationOutcome.PasswordRejected
        fill()
        viewModel.submit()
        viewModel.onPasswordChange("another-pass-1")
        viewModel.submit()
        viewModel.onDisplayNameChange("Maria L.")
        viewModel.submit()
        viewModel.onUsernameChange("maria-02")
        viewModel.submit()

        assertEquals(listOf("key-1", "key-1", "key-2", "key-3"), registration.calls.map { it.first })
    }

    @Test
    fun `404 is one generic message`() {
        registration.outcome = RegistrationOutcome.Unavailable
        fill()

        viewModel.submit()

        assertEquals(RegisterError.GYM_UNAVAILABLE, viewModel.state.value.error)
        assertTrue(auth.signIns.isEmpty())
    }

    @Test
    fun `each server refusal maps to its own error`() {
        listOf(
            RegistrationOutcome.Invalid to RegisterError.INVALID,
            RegistrationOutcome.UsernameTaken to RegisterError.USERNAME_TAKEN,
            RegistrationOutcome.QueueFull to RegisterError.QUEUE_FULL,
            RegistrationOutcome.KeyReused to RegisterError.CHANGED_TRY_AGAIN,
            RegistrationOutcome.PasswordRejected to RegisterError.PASSWORD_REJECTED,
            RegistrationOutcome.UsernameRejected to RegisterError.USERNAME_REJECTED,
            RegistrationOutcome.Failed to RegisterError.UNAVAILABLE,
            RegistrationOutcome.ServiceUnavailable(null) to RegisterError.SERVICE_UNAVAILABLE,
        ).forEach { (outcome, error) ->
            registration.outcome = outcome
            fill()
            viewModel.submit()
            assertEquals(outcome.toString(), error, viewModel.state.value.error)
        }
    }

    @Test
    fun `429 rounds the wait up to whole minutes and falls back to no hint`() {
        registration.outcome = RegistrationOutcome.RateLimited(61)
        fill()
        viewModel.submit()
        assertEquals(RegisterError.RATE_LIMITED, viewModel.state.value.error)
        assertEquals(2, viewModel.state.value.retryAfterMinutes)

        registration.outcome = RegistrationOutcome.RateLimited(null)
        viewModel.submit()
        assertNull(viewModel.state.value.retryAfterMinutes)
    }

    @Test
    fun `a key refused as reused is replaced for the next attempt`() {
        registration.outcome = RegistrationOutcome.KeyReused
        fill()
        viewModel.submit()
        viewModel.submit()

        assertNotEquals(registration.calls[0].first, registration.calls[1].first)
    }

    @Test
    fun `invalid input shows a field error and calls nothing`() {
        fill(gym = "")
        viewModel.submit()
        assertEquals(RegisterError.MISSING_FIELDS, viewModel.state.value.error)

        fill(user = "-bad-")
        viewModel.submit()
        assertEquals(RegisterError.USERNAME_FORMAT, viewModel.state.value.error)

        fill(name = "x".repeat(101))
        viewModel.submit()
        assertEquals(RegisterError.DISPLAY_NAME_INVALID, viewModel.state.value.error)

        fill(name = "Ma\u0007ria")
        viewModel.submit()
        assertEquals(RegisterError.DISPLAY_NAME_INVALID, viewModel.state.value.error)

        fill(password = "short")
        viewModel.submit()
        assertEquals(RegisterError.PASSWORD_LENGTH, viewModel.state.value.error)

        assertTrue(registration.calls.isEmpty())
    }


    @Test
    fun `after the request is accepted a failed sign-in is retried without sending the request again`() {
        auth.outcome = SignInOutcome.Unavailable
        fill()

        viewModel.submit()

        assertEquals(RegisterError.SIGN_IN_FAILED, viewModel.state.value.error)
        assertTrue(viewModel.state.value.registered)
        assertEquals("s3cret-pass", viewModel.state.value.password)

        auth.outcome = SignInOutcome.Success
        viewModel.submit()

        assertEquals(1, registration.calls.size)
        assertEquals(listOf("fit01_maria-01" to "s3cret-pass", "fit01_maria-01" to "s3cret-pass"), auth.signIns)
    }

    @Test
    fun `the password cannot be edited once the request was accepted`() {
        auth.outcome = SignInOutcome.Unavailable
        fill()
        viewModel.submit()

        viewModel.onPasswordChange("another-pass-1")

        assertEquals("s3cret-pass", viewModel.state.value.password)
        assertEquals(RegisterError.SIGN_IN_FAILED, viewModel.state.value.error)
    }

    @Test
    fun `editing an identity field after an accepted request starts a new attempt with a new key`() {
        auth.outcome = SignInOutcome.Unavailable
        fill()
        viewModel.submit()

        viewModel.onUsernameChange("maria-02")

        assertEquals(false, viewModel.state.value.registered)
        viewModel.submit()
        assertEquals(listOf("key-1", "key-2"), registration.calls.map { it.first })
    }

    @Test
    fun `success resets the whole form and the key`() {
        fill()
        viewModel.submit()

        assertEquals(RegisterUiState(), viewModel.state.value)

        fill()
        viewModel.submit()
        assertEquals(listOf("key-1", "key-2"), registration.calls.map { it.first })
    }

    @Test
    fun `going back resets the form and the key`() {
        registration.outcome = RegistrationOutcome.Failed
        fill()
        viewModel.submit()

        viewModel.reset()

        assertEquals(RegisterUiState(), viewModel.state.value)
        fill()
        viewModel.submit()
        assertEquals(listOf("key-1", "key-2"), registration.calls.map { it.first })
    }

    @Test
    fun `a service problem keeps the retry hint in minutes`() {
        registration.outcome = RegistrationOutcome.ServiceUnavailable(30)
        fill()

        viewModel.submit()

        assertEquals(1, viewModel.state.value.retryAfterMinutes)
    }

    @Test
    fun `the password is not part of the text form of the state`() {
        fill(password = "s3cret-pass")
        assertTrue(!viewModel.state.value.toString().contains("s3cret"))
    }

    @Test
    fun `shows progress while registering and ignores a second tap`() = kotlinx.coroutines.test.runTest {
        registration.gate = CompletableDeferred()
        fill()

        viewModel.state.test {
            awaitItem()
            viewModel.submit()
            viewModel.submit()
            assertTrue(expectMostRecentItem().loading)
            registration.gate!!.complete(Unit)
            assertEquals(false, awaitItem().loading)
        }
        assertEquals(1, registration.calls.size)
    }

    @Test
    fun `typing after an error clears it`() {
        registration.outcome = RegistrationOutcome.UsernameTaken
        fill()
        viewModel.submit()

        viewModel.onUsernameChange("maria-02")

        assertNull(viewModel.state.value.error)
    }
}
