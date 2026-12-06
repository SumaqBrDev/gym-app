package com.stratai.gym.saas.identity.adapter.out.clerk

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/** Backend API settings: the secret key is mandatory and the client never waits unbounded. */
class ClerkApiPropertiesTest {

    @EnableConfigurationProperties(ClerkApiProperties::class)
    class Config

    private val runner = ApplicationContextRunner().withUserConfiguration(Config::class.java)

    @Test
    fun `the secret key is mandatory and the url defaults to the public Clerk API`() {
        runner.run { assertEquals(true, it.startupFailure != null) }
        runner.withPropertyValues("clerk.api.secret-key= ").run { assertEquals(true, it.startupFailure != null) }
        runner.withPropertyValues("clerk.api.secret-key=\${CLERK_SECRET_KEY_NOT_SET_FOR_TEST}")
            .run { assertEquals(true, it.startupFailure != null) }

        runner.withPropertyValues("clerk.api.secret-key=sk_test_x").run { context ->
            val properties = context.getBean(ClerkApiProperties::class.java)
            assertEquals("https://api.clerk.com", properties.url)
            assertEquals(Duration.ofSeconds(2), properties.connectTimeout)
            assertEquals(Duration.ofSeconds(5), properties.readTimeout)
        }
    }

    @Test
    fun `the secret never travels over plain http except to a loopback host`() {
        assertFailsWith<IllegalArgumentException> { ClerkApiProperties("http://clerk.example.com", "sk") }
        assertFailsWith<IllegalArgumentException> { ClerkApiProperties("not a url", "sk") }
        ClerkApiProperties("http://localhost:8089", "sk")
        ClerkApiProperties("https://api.clerk.com/", "sk")
    }

    @Test
    fun `timeouts must be positive and at most ten seconds and the secret is not printed`() {
        assertFailsWith<IllegalArgumentException> { ClerkApiProperties(secretKey = "sk", connectTimeout = Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { ClerkApiProperties(secretKey = "sk", readTimeout = Duration.ofSeconds(11)) }
        assertFalse(ClerkApiProperties(secretKey = "sk_very_secret").toString().contains("sk_very_secret"))
    }
}
