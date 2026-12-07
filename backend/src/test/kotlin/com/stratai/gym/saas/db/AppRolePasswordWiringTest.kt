package com.stratai.gym.saas.db

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.AppRolePasswordCallback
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
}
