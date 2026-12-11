package com.stratai.gym.saas.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RegistrationApiTest {
    private fun problem(code: String) = """{"type":"about:blank","title":"t","status":0,"code":"$code"}"""

    @Test
    fun `201 and a 200 replay are both a registration`() {
        assertEquals(RegistrationOutcome.Registered, registrationOutcome(201, null, null))
        assertEquals(RegistrationOutcome.Registered, registrationOutcome(200, null, null))
    }

    @Test
    fun `404 is one answer whatever the cause`() {
        assertEquals(RegistrationOutcome.Unavailable, registrationOutcome(404, problem("REGISTRATION_UNAVAILABLE"), null))
        assertEquals(RegistrationOutcome.Unavailable, registrationOutcome(404, null, null))
    }

    @Test
    fun `409 is told apart by the problem code`() {
        assertEquals(RegistrationOutcome.UsernameTaken, registrationOutcome(409, problem("USERNAME_TAKEN"), null))
        assertEquals(RegistrationOutcome.QueueFull, registrationOutcome(409, problem("REGISTRATION_QUEUE_FULL"), null))
        assertEquals(RegistrationOutcome.KeyReused, registrationOutcome(409, problem("IDEMPOTENCY_KEY_REUSED"), null))
        assertEquals(RegistrationOutcome.Failed, registrationOutcome(409, problem("SOMETHING_NEW"), null))
    }

    @Test
    fun `422 is told apart by the problem code`() {
        assertEquals(RegistrationOutcome.PasswordRejected, registrationOutcome(422, problem("PASSWORD_REJECTED"), null))
        assertEquals(RegistrationOutcome.UsernameRejected, registrationOutcome(422, problem("USERNAME_REJECTED"), null))
        assertEquals(RegistrationOutcome.Failed, registrationOutcome(422, "not json", null))
    }

    @Test
    fun `400 validation failure is its own outcome`() {
        assertEquals(RegistrationOutcome.Invalid, registrationOutcome(400, problem("VALIDATION_FAILED"), null))
        assertEquals(RegistrationOutcome.Failed, registrationOutcome(400, null, null))
    }

    @Test
    fun `429 carries the retry hint only when it is a positive number of seconds`() {
        assertEquals(RegistrationOutcome.RateLimited(120), registrationOutcome(429, problem("REGISTRATION_RATE_LIMITED"), " 120 "))
        assertEquals(RegistrationOutcome.RateLimited(null), registrationOutcome(429, problem("REGISTRATION_RATE_LIMITED"), "Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(RegistrationOutcome.RateLimited(null), registrationOutcome(429, null, "0"))
        assertEquals(RegistrationOutcome.RateLimited(null), registrationOutcome(429, null, null))
    }

    @Test
    fun `server errors are a plain failure`() {
        assertEquals(RegistrationOutcome.Failed, registrationOutcome(503, problem("SERVICE_UNAVAILABLE"), "30"))
        assertEquals(RegistrationOutcome.Failed, registrationOutcome(500, null, null))
    }

    @Test
    fun `the password is not part of the text form of a registration`() {
        assertFalse(NewRegistration("fit01", "maria", "Maria", "s3cret-pass").toString().contains("s3cret"))
    }
}
