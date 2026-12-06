package com.stratai.gym.saas.identity.adapter.`in`.security

import com.stratai.gym.saas.identity.application.PrincipalDirectory
import com.stratai.gym.saas.identity.domain.AccessGuard
import java.time.Clock
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

private const val CORS_PREFLIGHT_MAX_AGE_SECONDS = 3600L

/**
 * Stateless JWT resource server for Clerk session tokens (design D5). Every endpoint requires a
 * valid bearer token; there is no session, no CSRF cookie and no form login. Who the caller is,
 * which gym they belong to and what they may do is read from the local database afterwards.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClerkProperties::class)
class SecurityConfig {

    @Bean
    fun jwtDecoder(clerk: ClerkProperties): JwtDecoder = ClerkJwtDecoder.create(clerk)

    /**
     * Browsers (the admin and superadmin web apps) may call the API only from the configured Clerk
     * parties. The bearer token travels in a header, so credentials (cookies) are never allowed.
     */
    @Bean
    fun corsConfigurationSource(clerk: ClerkProperties): CorsConfigurationSource {
        val configuration = CorsConfiguration().apply {
            allowedOrigins = clerk.parties.toList()
            allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            allowedHeaders = listOf(HttpHeaders.AUTHORIZATION, HttpHeaders.CONTENT_TYPE, HttpHeaders.ACCEPT_LANGUAGE, "Idempotency-Key")
            allowCredentials = false
            maxAge = CORS_PREFLIGHT_MAX_AGE_SECONDS
        }
        return UrlBasedCorsConfigurationSource().apply { registerCorsConfiguration("/**", configuration) }
    }

    @Bean
    fun securityFilterChain(http: HttpSecurity, directory: PrincipalDirectory, clock: Clock): SecurityFilterChain =
        http
            // Runs before authentication, so a preflight (which carries no token) is answered by the CORS filter.
            .cors { }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().authenticated() }
            .oauth2ResourceServer { resourceServer ->
                resourceServer
                    .jwt { }
                    .authenticationEntryPoint(ProblemResponses.unauthenticated)
                    .accessDeniedHandler(ProblemResponses.forbidden)
            }
            // Not a bean: a Filter bean would also be registered with the servlet container, outside the chain.
            .addFilterAfter(PrincipalResolutionFilter(directory, AccessGuard(clock)), BearerTokenAuthenticationFilter::class.java)
            .exceptionHandling {
                it.authenticationEntryPoint(ProblemResponses.unauthenticated)
                it.accessDeniedHandler(ProblemResponses.forbidden)
            }
            .build()
}
