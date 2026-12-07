package com.stratai.gym.saas.identity.adapter.out.clerk

import com.stratai.gym.saas.identity.application.IdentityProvider
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Wires the Clerk Backend API client as the application's [IdentityProvider]. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClerkApiProperties::class)
class ClerkApiConfig {

    @Bean
    fun identityProvider(properties: ClerkApiProperties): IdentityProvider = ClerkIdentityProvider(properties)
}
