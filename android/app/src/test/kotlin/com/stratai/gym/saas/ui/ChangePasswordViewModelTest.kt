package com.stratai.gym.saas.ui

import com.stratai.gym.saas.core.auth.PasswordChangeOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChangePasswordViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val account = FakeAccount()
    private val auth = FakeAuth()
    private val viewModel = ChangePasswordViewModel(account, auth)

    private fun fill(current: String = "temp-pass", new: String = "a-new-password", confirm: String = new) {
        viewModel.onCurrentChange(current)
        viewModel.onNewChange(new)
        viewModel.onConfirmChange(confirm)
    }

    @Test
    fun `a valid change calls the api and then signs out because the backend revoked every session`() {
        fill()

        viewModel.submit()

        assertEquals(listOf("temp-pass" to "a-new-password"), account.changes)
        assertEquals(1, auth.signOuts)
    }

    @Test
    fun `all password fields are cleared after submit`() {
        fill()
        account.outcome = PasswordChangeOutcome.CurrentPasswordInvalid

        viewModel.submit()

        with(viewModel.state.value) {
            assertEquals("", current)
            assertEquals("", new)
            assertEquals("", confirm)
        }
    }

    @Test
    fun `mismatching confirmation is refused locally`() {
        fill(confirm = "different-one")

        viewModel.submit()

        assertEquals(ChangePasswordError.MISMATCH, viewModel.state.value.error)
        assertTrue(account.changes.isEmpty())
    }

    @Test
    fun `the new password must have 8 to 128 characters`() {
        fill(new = "short12")
        viewModel.submit()
        assertEquals(ChangePasswordError.LENGTH, viewModel.state.value.error)

        fill(new = "x".repeat(129))
        viewModel.submit()
        assertEquals(ChangePasswordError.LENGTH, viewModel.state.value.error)
        assertTrue(account.changes.isEmpty())

        fill(new = "x".repeat(8))
        viewModel.submit()
        fill(new = "y".repeat(128))
        viewModel.submit()
        assertEquals(2, account.changes.size)
    }

    @Test
    fun `server refusals map to their own messages and keep the session`() {
        listOf(
            PasswordChangeOutcome.CurrentPasswordInvalid to ChangePasswordError.CURRENT_INVALID,
            PasswordChangeOutcome.PasswordRejected to ChangePasswordError.REJECTED,
            PasswordChangeOutcome.Conflict to ChangePasswordError.CONFLICT,
            PasswordChangeOutcome.TooManyAttempts to ChangePasswordError.TOO_MANY_ATTEMPTS,
            PasswordChangeOutcome.Failed to ChangePasswordError.UNAVAILABLE,
        ).forEach { (outcome, error) ->
            account.outcome = outcome
            fill()
            viewModel.submit()
            assertEquals(outcome.toString(), error, viewModel.state.value.error)
        }
        assertEquals(0, auth.signOuts)
    }
}
