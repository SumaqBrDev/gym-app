package com.stratai.gym.saas.identity.application

import com.github.benmanes.caffeine.cache.Ticker
import java.time.Duration
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/**
 * Registration limits no suite reaches: tests that register many accounts share one context and one limiter, and the
 * real limits (100 an hour) would cut them off. The limits themselves are tested on their own.
 */
@TestConfiguration(proxyBeanMethods = false)
class GenerousRegistrationLimits {
    @Bean
    @Primary
    fun generousRegistrationLimiter() = RegistrationLimiter(1_000_000, 100_000, 100_000, Duration.ofHours(1), Ticker.systemTicker())
}
