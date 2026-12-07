package com.stratai.gym.saas.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FailuresTest {
    @Test
    fun `the problem code decides the failure`() {
        assertEquals(FailureReason.MEMBERSHIP_EXPIRED, failureFor(403, """{"code":"MEMBERSHIP_EXPIRED"}"""))
        assertEquals(FailureReason.LOG_DATE_NOT_ALLOWED, failureFor(422, """{"code":"LOG_DATE_NOT_ALLOWED"}"""))
    }

    @Test
    fun `any other status or an unreadable body is a generic failure`() {
        assertEquals(FailureReason.OTHER, failureFor(403, """{"code":"FORBIDDEN"}"""))
        assertEquals(FailureReason.OTHER, failureFor(422, null))
        assertEquals(FailureReason.OTHER, failureFor(404, """{"code":"LOG_DATE_NOT_ALLOWED"}"""))
    }

    @Test
    fun `a server error is told apart from an unreadable client answer`() {
        assertEquals(FailureReason.SERVER, failureFor(500, "<html>"))
        assertEquals(FailureReason.SERVER, failureFor(503, null))
        assertEquals(FailureReason.OTHER, failureFor(400, "<html>"))
        assertEquals(FailureReason.MEMBERSHIP_EXPIRED, failureFor(403, "{\"code\":\"MEMBERSHIP_EXPIRED\"}"))
    }
}
