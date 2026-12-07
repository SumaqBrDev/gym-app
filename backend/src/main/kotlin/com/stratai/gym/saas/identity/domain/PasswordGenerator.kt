package com.stratai.gym.saas.identity.domain

import java.security.SecureRandom
import kotlin.random.asKotlinRandom

/**
 * Generates the initial and reset passwords handed to users once (account-provisioning: Generated password).
 *
 * Every password has [LENGTH] characters and at least one lowercase letter, uppercase letter, digit
 * and symbol, so it satisfies any reasonable composition rule. Characters come from a
 * cryptographically secure source; the result is never stored or logged by this class.
 */
class PasswordGenerator(internal val random: SecureRandom = SecureRandom()) {

    private val kotlinRandom = random.asKotlinRandom()

    /** A fresh random password. */
    fun generate(): String {
        val required = CLASSES.map { it.random(kotlinRandom) }
        val rest = List(LENGTH - required.size) { ALL.random(kotlinRandom) }
        return (required + rest).shuffled(random).joinToString("")
    }

    companion object {
        const val LENGTH = 16
        const val SYMBOLS = "!@#\$%^&*-_+=?"

        private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
        private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        private const val DIGITS = "0123456789"
        private val CLASSES = listOf(LOWER, UPPER, DIGITS, SYMBOLS)
        private val ALL = CLASSES.joinToString("")
    }
}
