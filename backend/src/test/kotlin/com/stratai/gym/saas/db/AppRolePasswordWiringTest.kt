package com.stratai.gym.saas.db

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.AppRolePasswordCallback
import com.stratai.gym.saas.shared.AppRolePasswordConfig
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

/** The application's own Flyway run provisions the runtime role password, not just a hand-built Flyway in a test. */
@Import(TestcontainersConfiguration::class)
@SpringBootTest
class AppRolePasswordWiringTest @Autowired constructor(private val flyway: Flyway) {

    @Test
    fun `the application Flyway carries the app role password callback`() {
        assertTrue(flyway.configuration.callbacks.any { it is AppRolePasswordCallback })
    }

    @Test
    fun `the config rejects an invalid password format at startup`() {
        assertFailsWith<IllegalArgumentException> { AppRolePasswordConfig().appRolePasswordCallback("gym_app", "secret", "md5") }
    }

    @Test
    fun `the config accepts both formats`() {
        AppRolePasswordConfig().appRolePasswordCallback("gym_app", "secret", "plaintext")
        AppRolePasswordConfig().appRolePasswordCallback("gym_app", "secret", "scram-verifier")
    }
}
