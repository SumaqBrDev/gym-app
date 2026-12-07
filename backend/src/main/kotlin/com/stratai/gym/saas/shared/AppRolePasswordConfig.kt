package com.stratai.gym.saas.shared

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Registers the Flyway callback that sets the runtime role's password from the same value the application uses to
 * connect (`DB_APP_PASSWORD`), so the role and the application can never disagree.
 */
@Configuration(proxyBeanMethods = false)
class AppRolePasswordConfig {

    @Bean
    fun appRolePasswordCallback(
        @Value("\${spring.datasource.username}") role: String,
        @Value("\${spring.datasource.password}") password: String,
    ): AppRolePasswordCallback = AppRolePasswordCallback(role, password)
}
