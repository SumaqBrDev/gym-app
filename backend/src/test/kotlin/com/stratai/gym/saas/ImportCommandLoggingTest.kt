package com.stratai.gym.saas

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.SpringApplication
import org.springframework.boot.WebApplicationType
import org.springframework.boot.logging.LogLevel
import org.springframework.boot.logging.LoggingSystem
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** The silenced loggers must take effect on a real failing start, not only be present in the settings map. */
@ExtendWith(OutputCaptureExtension::class)
class ImportCommandLoggingTest {
    @Configuration(proxyBeanMethods = false)
    class FailingStartup {
        @Bean
        fun database(): Any = throw IllegalStateException("UnknownHostException: owner:marker-secret@bad-host")
    }

    @Test
    fun `a failing startup does not log the cause chain, so a secret in a cause never reaches the output`(output: CapturedOutput) {
        val application = SpringApplication(FailingStartup::class.java).apply { setWebApplicationType(WebApplicationType.NONE) }
        applyImportCommandSettings(application)

        try {
            assertFailsWith<RuntimeException> { application.run() }
        } finally {
            val logging = LoggingSystem.get(javaClass.classLoader)
            listOf("org.springframework.context", "org.springframework.boot.web.server.servlet.context", "org.springframework.boot.SpringApplication", "org.springframework.boot.diagnostics.LoggingFailureAnalysisReporter", "com.zaxxer.hikari")
                .forEach { logging.setLogLevel(it, LogLevel.INFO) }
        }

        assertFalse("marker-secret" in output.all, output.all)
    }
}
