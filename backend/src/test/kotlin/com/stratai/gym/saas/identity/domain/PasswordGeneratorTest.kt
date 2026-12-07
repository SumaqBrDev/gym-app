package com.stratai.gym.saas.identity.domain

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** account-provisioning: Generated password. */
class PasswordGeneratorTest {
    private val generator = PasswordGenerator()

    @Test
    fun `passwords are 16 characters and mix all four character classes`() {
        repeat(2_000) {
            val password = generator.generate()

            assertEquals(16, password.length)
            assertTrue(password.any { it in 'a'..'z' }, "lowercase missing in a generated password")
            assertTrue(password.any { it in 'A'..'Z' }, "uppercase missing in a generated password")
            assertTrue(password.any { it in '0'..'9' }, "digit missing in a generated password")
            assertTrue(password.any { it in PasswordGenerator.SYMBOLS }, "symbol missing in a generated password")
        }
    }

    @Test
    fun `passwords only use the documented alphabet and never repeat`() {
        val alphabet = ('a'..'z') + ('A'..'Z') + ('0'..'9') + PasswordGenerator.SYMBOLS.toList()

        val passwords = List(2_000) { generator.generate() }

        assertTrue(passwords.all { password -> password.all { it in alphabet } })
        assertEquals(passwords.size, passwords.toSet().size)
    }

    @Test
    fun `the default source is a SecureRandom`() {
        assertTrue(PasswordGenerator().random is SecureRandom)
    }
}
