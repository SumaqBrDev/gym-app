package com.stratai.gym.saas.core.auth

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClerkTokenProviderTest {
    @Test
    fun `returns the facade token`() = runTest {
        val provider = ClerkTokenProvider(FakeAuthFacade(token = "jwt"))

        assertEquals("jwt", provider.token())
    }

    @Test
    fun `returns null when nobody is signed in`() = runTest {
        assertEquals(null, ClerkTokenProvider(FakeAuthFacade(token = null)).token())
    }

    @Test
    fun `fetches the token off the caller thread on the IO dispatcher`() = runTest {
        val facade = FakeAuthFacade(token = "jwt")

        ClerkTokenProvider(facade).token()

        assertTrue(facade.tokenThread, facade.tokenThread.startsWith("DefaultDispatcher-worker"))
    }
}
