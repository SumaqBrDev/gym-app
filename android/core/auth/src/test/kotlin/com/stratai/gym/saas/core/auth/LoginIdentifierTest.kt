package com.stratai.gym.saas.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginIdentifierTest {
    @Test
    fun `composes the gym code and the username with an underscore`() {
        assertEquals("fit01_maria", LoginIdentifier.compose("fit01", "maria"))
    }

    @Test
    fun `keeps a hyphen of the username, the only separator it may hold besides the underscore of the identifier`() {
        assertEquals("fit01_maria-perez", LoginIdentifier.compose("fit01", "Maria-Perez"))
    }

    @Test
    fun `trims both parts and lowercases the result`() {
        assertEquals("fit01_maria", LoginIdentifier.compose("  FIT01 ", " Maria\t"))
    }

    @Test
    fun `the platform superadmin code composes the same way`() {
        assertEquals("platform_root", LoginIdentifier.compose("Platform", "root"))
    }

    @Test
    fun `a blank part gives no identifier`() {
        assertNull(LoginIdentifier.compose("", "maria"))
        assertNull(LoginIdentifier.compose("fit01", "   "))
    }

    @Test
    fun `lowercasing ignores the device locale`() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr"))
        try {
            assertEquals("iis_ilker", LoginIdentifier.compose("IIS", "ILKER"))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }
}
