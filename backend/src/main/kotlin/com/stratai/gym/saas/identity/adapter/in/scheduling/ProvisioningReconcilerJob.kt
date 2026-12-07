package com.stratai.gym.saas.identity.adapter.`in`.scheduling

import com.stratai.gym.saas.identity.application.ReconcileProvisioningUseCase
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/**
 * Runs the provisioning reconciler (design D8) on a fixed delay, so two runs never overlap in one instance
 * (several instances are safe too: every state change is fenced). On by default; `identity.reconciler.enabled=false`
 * turns it off (tests, the superadmin bootstrap command). A run that fails is logged and the next one tries again.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = ["identity.reconciler.enabled"], havingValue = "true", matchIfMissing = true)
class ProvisioningReconcilerJob(private val reconciler: ReconcileProvisioningUseCase) {

    @Scheduled(
        initialDelayString = "\${identity.reconciler.interval:PT1M}",
        fixedDelayString = "\${identity.reconciler.interval:PT1M}",
    )
    fun run() {
        try {
            val report = reconciler.reconcile()
            if (report.linked + report.removed + report.skipped + report.failed > 0 || report.stoppedEarly) {
                logger.info("Provisioning reconciliation: {}", report)
            }
        } catch (e: RuntimeException) {
            logger.warn("Provisioning reconciliation failed: {}", e.javaClass.simpleName)
        }
    }

    private companion object {
        val logger = LoggerFactory.getLogger(ProvisioningReconcilerJob::class.java)
    }
}
