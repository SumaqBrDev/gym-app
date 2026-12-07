package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.PasswordGenerator
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Exposes the framework-free domain [PasswordGenerator] to the use cases that need it. */
@Configuration(proxyBeanMethods = false)
class ProvisioningConfig {

    @Bean
    fun passwordGenerator(): PasswordGenerator = PasswordGenerator()
}
