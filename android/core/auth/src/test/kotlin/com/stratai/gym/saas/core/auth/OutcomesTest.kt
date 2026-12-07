package com.stratai.gym.saas.core.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class OutcomesTest {
    @Test
    fun `any rejected credential is one generic outcome`() {
        val codes = listOf("form_password_incorrect", "form_identifier_not_found", "form_param_format_invalid")
        codes.forEach { assertEquals(SignInOutcome.InvalidCredentials, SignInFailures.classify(422, listOf(it))) }
        assertEquals(SignInOutcome.InvalidCredentials, SignInFailures.classify(401, emptyList()))
    }

    @Test
    fun `too many requests has its own outcome from the status or the code`() {
        assertEquals(SignInOutcome.TooManyRequests, SignInFailures.classify(429, emptyList()))
        assertEquals(SignInOutcome.TooManyRequests, SignInFailures.classify(422, listOf("too_many_requests")))
    }

    @Test
    fun `a failure without an http answer or a server error is unavailable`() {
        assertEquals(SignInOutcome.Unavailable, SignInFailures.classify(null, emptyList()))
        assertEquals(SignInOutcome.Unavailable, SignInFailures.classify(503, emptyList()))
    }

    @Test
    fun `204 is a successful password change`() {
        assertEquals(PasswordChangeOutcome.Success, passwordChangeOutcome(204, null))
    }

    @Test
    fun `422 distinguishes a wrong current password from a rejected new one`() {
        assertEquals(PasswordChangeOutcome.CurrentPasswordInvalid, passwordChangeOutcome(422, """{"code":"CURRENT_PASSWORD_INVALID"}"""))
        assertEquals(PasswordChangeOutcome.PasswordRejected, passwordChangeOutcome(422, """{"code":"PASSWORD_REJECTED","detail":"breached"}"""))
    }

    @Test
    fun `409 asks the user to change the password again`() {
        assertEquals(PasswordChangeOutcome.Conflict, passwordChangeOutcome(409, """{"code":"CONFLICT"}"""))
    }

    @Test
    fun `429 tells the user to wait before trying again`() {
        assertEquals(PasswordChangeOutcome.TooManyAttempts, passwordChangeOutcome(429, """{"code":"TOO_MANY_PASSWORD_ATTEMPTS"}"""))
        assertEquals(PasswordChangeOutcome.TooManyAttempts, passwordChangeOutcome(429, null))
    }

    @Test
    fun `anything else is a plain failure`() {
        assertEquals(PasswordChangeOutcome.Failed, passwordChangeOutcome(503, null))
        assertEquals(PasswordChangeOutcome.Failed, passwordChangeOutcome(422, "not json"))
        assertEquals(PasswordChangeOutcome.Failed, passwordChangeOutcome(400, """{"code":"VALIDATION_FAILED"}"""))
    }
}
