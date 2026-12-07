package com.stratai.gym.saas.media.adapter.`in`.scheduling

import com.stratai.gym.saas.media.application.CleanUpMediaUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/**
 * Runs the media cleanup on a fixed delay, so two runs never overlap in one instance (several instances are safe too:
 * every delete is conditional). On by default; `media.cleanup.enabled=false` turns it off (tests). A run that fails is
 * logged and the next one tries again.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = ["media.cleanup.enabled"], havingValue = "true", matchIfMissing = true)
class MediaCleanupJob(private val cleanup: CleanUpMediaUseCase) {

    @Scheduled(
        initialDelayString = "\${media.cleanup.interval:PT15M}",
        fixedDelayString = "\${media.cleanup.interval:PT15M}",
    )
    fun run() {
        try {
            val report = cleanup.cleanUp()
            if (report.deleted + report.skipped + report.failed > 0 || report.stoppedEarly) {
                logger.info("Media cleanup: {}", report)
            }
        } catch (e: RuntimeException) {
            logger.warn("Media cleanup failed: {}", e.javaClass.simpleName)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(MediaCleanupJob::class.java)
    }
}
