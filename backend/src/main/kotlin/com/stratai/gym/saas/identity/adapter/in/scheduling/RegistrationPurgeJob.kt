package com.stratai.gym.saas.identity.adapter.`in`.scheduling

import com.stratai.gym.saas.identity.application.PurgeRegistrationsUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/**
 * Runs the purge of expired self-registrations (design D14) hourly on a fixed delay, so two runs never overlap in one
 * instance (several instances are safe too: each request is locked and re-checked). On by default;
 * `identity.registration.purge.enabled=false` turns it off. A run that fails is logged and the next one tries again.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = ["identity.registration.purge.enabled"], havingValue = "true", matchIfMissing = true)
class RegistrationPurgeJob(private val purger: PurgeRegistrationsUseCase) {

    @Scheduled(
        initialDelayString = "\${identity.registration.purge.interval:PT1H}",
        fixedDelayString = "\${identity.registration.purge.interval:PT1H}",
    )
    fun run() {
        try {
            val report = purger.purge()
            if (report.purged + report.failed > 0) logger.info("Registration purge: {}", report)
        } catch (e: RuntimeException) {
            logger.warn("Registration purge failed: {}", e.javaClass.simpleName)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(RegistrationPurgeJob::class.java)
    }
}
