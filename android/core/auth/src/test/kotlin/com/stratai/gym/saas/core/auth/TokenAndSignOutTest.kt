package com.stratai.gym.saas.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenAndSignOutTest {
    @Test
    fun `only 401 403 and 404 mean the session is gone`() {
        listOf(401, 403, 404).forEach { assertTrue("$it", TokenFailures.sessionGone(it)) }
    }

    @Test
    fun `timeouts rate limits other client errors and server errors are transient`() {
        listOf(null, 400, 408, 409, 422, 429, 500, 502, 503).forEach { assertFalse("$it", TokenFailures.sessionGone(it)) }
    }

    @Test
    fun `a failed sign out routes to signed out locally even if the SDK still reports a session`() {
        val signOut = LocalSignOut()

        assertEquals(AuthState.SIGNED_IN, signOut.project(AuthState.SIGNED_IN))
        signOut.markFailed()

        assertEquals(AuthState.SIGNED_OUT, signOut.project(AuthState.SIGNED_IN))
        assertTrue(signOut.isSignedOutLocally)
    }

    @Test
    fun `the local sign out only masks a signed in state and ends with the next sign in`() {
        val signOut = LocalSignOut()
        signOut.markFailed()

        assertEquals(AuthState.INITIALIZING, signOut.project(AuthState.INITIALIZING))
        assertEquals(AuthState.FAILED, signOut.project(AuthState.FAILED))

        signOut.clear()

        assertFalse(signOut.isSignedOutLocally)
        assertEquals(AuthState.SIGNED_IN, signOut.project(AuthState.SIGNED_IN))
    }
}
