package com.stratai.gym.saas.identity.adapter.`in`.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain

/**
 * The public registration endpoint has its own chain (design D5). A caller who is registering has no account, so no
 * token can be asked of them; and in the main chain a stale or invalid bearer token a client still holds would turn
 * the call into a 401, or into the gate's 403. This chain has no resource server and no principal resolution, so the
 * `Authorization` header is never read. It matches only `/registrations`, and nothing else is public.
 *
 * There is no CORS configuration: the caller is the native app, not a browser.
 */
@Configuration(proxyBeanMethods = false)
class RegistrationSecurityConfig {

    @Bean
    @Order(1)
    fun registrationSecurityFilterChain(http: HttpSecurity): SecurityFilterChain =
        http
            .securityMatcher("/registrations")
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .build()
}
