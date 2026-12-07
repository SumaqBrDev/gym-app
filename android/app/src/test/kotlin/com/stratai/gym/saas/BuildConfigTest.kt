package com.stratai.gym.saas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The debug build points at the host machine from the emulator unless `-PapiBaseUrl` overrides it. */
class BuildConfigTest {
    @Test
    fun `the debug build targets the emulator host by default`() {
        assertTrue(BuildConfig.DEBUG)
        assertEquals("http://10.0.2.2:8080/", BuildConfig.API_BASE_URL)
    }

    @Test
    fun `the base url ends with a slash because Retrofit requires it`() {
        assertTrue(BuildConfig.API_BASE_URL.endsWith("/"))
    }
}
