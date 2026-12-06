package com.stratai.gym.saas.identity.adapter.`in`.security

import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.web.SecurityFilterChain

/**
 * Stateless JWT resource server for Clerk session tokens (design D5). Every endpoint requires a
 * valid bearer token; there is no session, no CSRF cookie and no form login. Who the caller is,
 * which gym they belong to and what they may do is read from the local database afterwards.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ClerkProperties::class)
class SecurityConfig {

    /**
     * Verifies the RS256 signature against the Clerk JWKS, then `exp`/`nbf`, `iss`, the `azp`
     * allowlist, the presence of `sub`, `exp` and `iat`, and that the session is not pending. The algorithm is pinned so a symmetric token cannot be
     * validated against a public key.
     */
    @Bean
    fun jwtDecoder(clerk: ClerkProperties): JwtDecoder =
        NimbusJwtDecoder.withJwkSetUri(clerk.jwksUri)
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            // Required at the Nimbus layer: Spring's Jwt invents `iat` from `exp` when it is absent,
            // so a validator on the decoded Jwt could never tell that the claim was missing.
            .jwtProcessorCustomizer { it.jwtClaimsSetVerifier = DefaultJWTClaimsVerifier<SecurityContext>(null, REQUIRED_CLAIMS) }
            .build().apply {
            setJwtValidator(
                DelegatingOAuth2TokenValidator(
                    JwtValidators.createDefaultWithIssuer(clerk.issuer),
                    AuthorizedPartyValidator(clerk.parties),
                    SubjectValidator(),
                    SessionStatusValidator(),
                ),
            )
        }

    @Bean
    fun securityFilterChain(http: HttpSecurity): SecurityFilterChain =
        http
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().authenticated() }
            .oauth2ResourceServer { resourceServer ->
                resourceServer
                    .jwt { }
                    .authenticationEntryPoint(ProblemResponses.unauthenticated)
                    .accessDeniedHandler(ProblemResponses.forbidden)
            }
            .exceptionHandling {
                it.authenticationEntryPoint(ProblemResponses.unauthenticated)
                it.accessDeniedHandler(ProblemResponses.forbidden)
            }
            .build()
}

private val REQUIRED_CLAIMS = setOf("exp", "iat")
