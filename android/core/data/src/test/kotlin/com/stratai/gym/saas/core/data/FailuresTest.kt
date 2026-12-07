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
        assertEquals(FailureReason.BAD_REQUEST, failureFor(400, "<html>"))
        assertEquals(FailureReason.MEMBERSHIP_EXPIRED, failureFor(403, "{\"code\":\"MEMBERSHIP_EXPIRED\"}"))
    }

    @Test
    fun `too many pending uploads is its own failure and needs its code`() {
        assertEquals(FailureReason.TOO_MANY_PENDING_UPLOADS, failureFor(429, """{"code":"TOO_MANY_PENDING_UPLOADS"}"""))
        assertEquals(FailureReason.OTHER, failureFor(429, null))
        assertEquals(FailureReason.CONFLICT, failureFor(409, """{"code":"CONFLICT"}"""))
    }

    @Test
    fun `an oversized or rejected announcement is told apart`() {
        assertEquals(FailureReason.PAYLOAD_TOO_LARGE, failureFor(413, null))
        assertEquals(FailureReason.PAYLOAD_TOO_LARGE, failureFor(413, """{"code":"PAYLOAD_TOO_LARGE"}"""))
        assertEquals(FailureReason.BAD_REQUEST, failureFor(400, """{"code":"VALIDATION_FAILED"}"""))
    }

    @Test
    fun `the program cap needs its code and its status`() {
        assertEquals(FailureReason.TOO_MANY_PROGRAMS, failureFor(409, """{"code":"TOO_MANY_PROGRAMS"}"""))
        assertEquals(FailureReason.CONFLICT, failureFor(409, null))
        assertEquals(FailureReason.OTHER, failureFor(422, """{"code":"TOO_MANY_PROGRAMS"}"""))
    }
}
