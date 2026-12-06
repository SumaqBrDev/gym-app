package com.stratai.gym.saas.identity.adapter.`in`.security

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Configuration

/** The Clerk settings are mandatory: without them the application must not start (fail loudly). */
class ClerkPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ClerkProperties::class)
    class Config

    private val runner = ApplicationContextRunner().withUserConfiguration(Config::class.java)

    @Test
    fun `a missing frontend api stops the context`() {
        runner.withPropertyValues("clerk.allowed-parties=https://app.example.com").run { context ->
            assertNotNull(context.startupFailure)
        }
    }

    @Test
    fun `a missing allowed parties list stops the context`() {
        runner.withPropertyValues("clerk.frontend-api=https://clerk.example.com").run { context ->
            assertNotNull(context.startupFailure)
        }
    }

    @Test
    fun `blank values stop the context`() {
        runner.withPropertyValues("clerk.frontend-api= ", "clerk.allowed-parties=a").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues("clerk.frontend-api=https://c.example.com", "clerk.allowed-parties= , ")
            .run { assertNotNull(it.startupFailure) }
    }

    @Test
    fun `an unresolved environment placeholder stops the context`() {
        runner.withPropertyValues(
            "clerk.frontend-api=\${CLERK_FRONTEND_API_NOT_SET_FOR_TEST}",
            "clerk.allowed-parties=https://app.example.com",
        ).run { assertNotNull(it.startupFailure) }
    }

    @Test
    fun `a plain http issuer is rejected unless insecure issuers are explicitly allowed`() {
        runner.withPropertyValues("clerk.frontend-api=http://clerk.example.com", "clerk.allowed-parties=https://app.example.com")
            .run { assertNotNull(it.startupFailure) }
    }

    @Test
    fun `a plain http issuer is accepted when the insecure issuer flag is set`() {
        runner.withPropertyValues(
            "clerk.frontend-api=http://localhost:8089",
            "clerk.allowed-parties=https://app.example.com",
            "clerk.allow-insecure-issuer=true",
        ).run { context ->
            assertTrue(context.startupFailure == null)
            assertEquals("http://localhost:8089", context.getBean(ClerkProperties::class.java).issuer)
        }
    }

    @Test
    fun `the jwks settings default to 2s timeouts, a 5 minute cache and a 30s refetch throttle`() {
        runner.withPropertyValues("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=https://app.example.com")
            .run { context ->
                val jwks = context.getBean(ClerkProperties::class.java).jwks

                assertEquals(java.time.Duration.ofSeconds(2), jwks.connectTimeout)
                assertEquals(java.time.Duration.ofSeconds(2), jwks.readTimeout)
                assertEquals(java.time.Duration.ofMinutes(5), jwks.cacheTtl)
                assertEquals(java.time.Duration.ofSeconds(30), jwks.minRefetchInterval)
            }
    }

    @Test
    fun `the jwks settings can be overridden and must be positive`() {
        val base = arrayOf("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=https://app.example.com")
        runner.withPropertyValues(*base, "clerk.jwks.connect-timeout=500ms", "clerk.jwks.cache-ttl=1m").run { context ->
            val jwks = context.getBean(ClerkProperties::class.java).jwks

            assertEquals(java.time.Duration.ofMillis(500), jwks.connectTimeout)
            assertEquals(java.time.Duration.ofMinutes(1), jwks.cacheTtl)
        }
        runner.withPropertyValues(*base, "clerk.jwks.read-timeout=0s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*base, "clerk.jwks.min-refetch-interval=-1s").run { assertNotNull(it.startupFailure) }
    }

    private val secure = arrayOf("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=https://app.example.com")
    private val insecure = secure + "clerk.allow-insecure-issuer=true"

    @Test
    fun `the refetch throttle must be at least 5 seconds outside test mode`() {
        runner.withPropertyValues(*secure, "clerk.jwks.min-refetch-interval=4s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.min-refetch-interval=0s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.min-refetch-interval=5s").run { assertTrue(it.startupFailure == null) }
        runner.withPropertyValues(*insecure, "clerk.jwks.min-refetch-interval=0s").run { assertTrue(it.startupFailure == null) }
    }

    @Test
    fun `the cache ttl must be between 30 seconds and 1 hour`() {
        runner.withPropertyValues(*secure, "clerk.jwks.cache-ttl=29s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.cache-ttl=3601s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.cache-ttl=30s").run { assertTrue(it.startupFailure == null) }
        runner.withPropertyValues(*secure, "clerk.jwks.cache-ttl=1h").run { assertTrue(it.startupFailure == null) }
    }

    @Test
    fun `a short cache ttl is only accepted in test mode but the 1 hour ceiling always applies`() {
        runner.withPropertyValues(*insecure, "clerk.jwks.cache-ttl=1s").run { assertTrue(it.startupFailure == null) }
        runner.withPropertyValues(*insecure, "clerk.jwks.cache-ttl=2h").run { assertNotNull(it.startupFailure) }
    }

    private fun partiesFail(parties: String, vararg extra: String) =
        runner.withPropertyValues("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=$parties", *extra)
            .run { assertNotNull(it.startupFailure, "expected '$parties' to be rejected") }

    @Test
    fun `wildcard and null origins are rejected`() {
        listOf("*", "null", "NULL", "https://*.example.com", "https://app.example.com, *").forEach {
            partiesFail(it)
            partiesFail(it, "clerk.allow-insecure-issuer=true")
        }
    }

    @Test
    fun `origins with a path, query, fragment or user info are rejected`() {
        listOf(
            "https://app.example.com/",
            "https://app.example.com/admin",
            "https://app.example.com?x=1",
            "https://app.example.com#top",
            "https://user@app.example.com",
        ).forEach { partiesFail(it) }
    }

    @Test
    fun `origins without an http or https scheme and host are rejected`() {
        listOf("app.example.com", "ftp://app.example.com", "//app.example.com", "https://", "https:///x", "javascript:alert(1)")
            .forEach { partiesFail(it) }
    }

    @Test
    fun `one invalid entry rejects the whole list`() {
        partiesFail("https://app.example.com, https://app.example.com/path")
    }

    @Test
    fun `plain http origins are rejected unless the insecure issuer flag is set`() {
        partiesFail("http://app.example.com")
        runner.withPropertyValues(*insecure.filterNot { it.startsWith("clerk.allowed-parties") }.toTypedArray(), "clerk.allowed-parties=http://localhost:5173")
            .run { context ->
                assertTrue(context.startupFailure == null)
                assertEquals(setOf("http://localhost:5173"), context.getBean(ClerkProperties::class.java).parties)
            }
    }

    @Test
    fun `loopback http origins are accepted without the insecure flag but every other http origin is not`() {
        listOf("http://localhost", "http://localhost:5173", "http://127.0.0.1", "http://127.0.0.1:3000").forEach { origin ->
            runner.withPropertyValues("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=$origin, https://app.example.com")
                .run { context ->
                    assertTrue(context.startupFailure == null, "expected $origin to be accepted: ${context.startupFailure}")
                    assertTrue(origin in context.getBean(ClerkProperties::class.java).parties)
                }
        }
        listOf(
            "http://localhost.evil.com",
            "http://127.0.0.1.evil.com",
            "http://127.0.0.2:3000",
            "http://[::1]:3000",
            "http://0.0.0.0:3000",
            "http://LOCALHOST.example.com",
        ).forEach { partiesFail(it) }
    }

    @Test
    fun `scheme host and port origins are accepted and trimmed`() {
        runner.withPropertyValues(
            "clerk.frontend-api=https://clerk.example.com",
            "clerk.allowed-parties= https://app.example.com , https://admin.example.com:8443 ",
        ).run { context ->
            assertEquals(
                setOf("https://app.example.com", "https://admin.example.com:8443"),
                context.getBean(ClerkProperties::class.java).parties,
            )
        }
    }

    private fun warnings(block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(ClerkProperties::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
    }

    @Test
    fun `enabling the insecure issuer flag logs a startup warning`() {
        val messages = warnings { runner.withPropertyValues(*insecure).run { assertTrue(it.startupFailure == null) } }

        assertEquals(1, messages.size, "expected exactly one warning but saw $messages")
        assertTrue(messages.single().contains("allow-insecure-issuer"))
    }

    @Test
    fun `a secure configuration logs no warning`() {
        val messages = warnings { runner.withPropertyValues(*secure).run { assertTrue(it.startupFailure == null) } }

        assertTrue(messages.isEmpty(), "unexpected warnings $messages")
    }

    @Test
    fun `the jwks timeouts must be positive and at most 10 seconds`() {
        runner.withPropertyValues(*secure, "clerk.jwks.connect-timeout=11s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.read-timeout=11s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.connect-timeout=0s").run { assertNotNull(it.startupFailure) }
        runner.withPropertyValues(*secure, "clerk.jwks.connect-timeout=10s", "clerk.jwks.read-timeout=10s")
            .run { assertTrue(it.startupFailure == null) }
        runner.withPropertyValues(*insecure, "clerk.jwks.read-timeout=11s").run { assertNotNull(it.startupFailure) }
    }

    @Test
    fun `an https issuer is accepted without the insecure issuer flag`() {
        runner.withPropertyValues("clerk.frontend-api=https://clerk.example.com", "clerk.allowed-parties=https://app.example.com")
            .run { assertTrue(it.startupFailure == null) }
    }

    @Test
    fun `issuer drops the trailing slash and the jwks url is derived from it`() {
        runner.withPropertyValues(
            "clerk.frontend-api=https://clerk.example.com/",
            "clerk.allowed-parties=https://app.example.com, https://admin.example.com:8443 ,",
        ).run { context ->
            val clerk = context.getBean(ClerkProperties::class.java)

            assertEquals("https://clerk.example.com", clerk.issuer)
            assertEquals("https://clerk.example.com/.well-known/jwks.json", clerk.jwksUri)
            assertEquals(setOf("https://app.example.com", "https://admin.example.com:8443"), clerk.parties)
            assertTrue(context.startupFailure == null)
        }
    }
}
