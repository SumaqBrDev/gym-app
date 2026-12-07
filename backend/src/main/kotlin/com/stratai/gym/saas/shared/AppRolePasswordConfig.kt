package com.stratai.gym.saas.shared

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Registers the Flyway callback that sets the runtime role's password from the same value the application uses to
 * connect (`DB_APP_PASSWORD`), so the role and the application can never disagree. `gym.database.app-password-format`
 * (`DB_APP_PASSWORD_FORMAT`) selects `scram-verifier` (default) or `plaintext`; any other value fails startup.
 */
@Configuration(proxyBeanMethods = false)
class AppRolePasswordConfig {

    @Bean
    fun appRolePasswordCallback(
        @Value("\${spring.datasource.username}") role: String,
        @Value("\${spring.datasource.password}") password: String,
        @Value("\${gym.database.app-password-format:scram-verifier}") format: String,
    ): AppRolePasswordCallback = AppRolePasswordCallback(role, password, AppPasswordFormat.parse(format))
}
