package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.benmanes.caffeine.cache.Ticker
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.identity.application.RegistrationLimiter
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.support.TransactionTemplate

/** member-self-registration: Registration abuse controls. Low limits and a fake clock, in a context of their own. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class, RegistrationRateLimitEndpointsTest.LowLimits::class)
@AutoConfigureMockMvc
@SpringBootTest
class RegistrationRateLimitEndpointsTest @Autowired constructor(
    private val mvc: MockMvc,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val clock: LowLimits.Clock,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class LowLimits {
        class Clock : Ticker {
            private val nanos = AtomicLong()
            override fun read() = nanos.get()
            fun advance(by: Duration) = nanos.addAndGet(by.toNanos())
        }

        @Bean
        fun limiterClock() = Clock()

        @Bean
        @Primary
        fun lowRegistrationLimiter(clock: Clock) = RegistrationLimiter(globalMax = 1_000, perCodeMax = 4, perUsernameMax = 2, window = Duration.ofHours(1), ticker = clock)
    }

    @AfterTest
    fun reset() = clerk.reset()

    private fun seedGym(): String {
        val code = "g" + UUID.randomUUID().toString().replace("-", "").take(8)
        TenantContextHolder.with(TenantContext(null, null, Role.SYSTEM)) {
            tx.execute {
                jdbc.update(
                    "insert into gym (code, name, language, timezone, valid_until, member_self_registration) values (?, ?, 'en', 'UTC', current_date + 30, true)",
                    code, code,
                )
            }
        }
        return code
    }

    private fun register(code: String, username: String) = mvc.perform(
        post("/registrations").contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", UUID.randomUUID().toString())
            .content("""{"gymCode":"$code","username":"$username","displayName":"Ana","password":"my-own-passphrase"}"""),
    )

    @Test
    fun `a username over its limit gets 429 with Retry-After and no Clerk call`() {
        val code = seedGym()
        register(code, "ana").andExpect(status().isCreated)
        register(code, "ana").andExpect(status().isConflict)
        val callsBefore = clerk.created.size

        register(code, "ana").andExpect(status().isTooManyRequests)
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "3600"))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(jsonPath("$.code").value("REGISTRATION_RATE_LIMITED"))

        assertEquals(callsBefore, clerk.created.size)
    }

    @Test
    fun `the username limit is counted before the lookup, so an unknown gym and a real one answer 429 alike`() {
        val real = seedGym()
        val unknown = "nosuch" + UUID.randomUUID().toString().take(6).replace("-", "")

        val realAnswers = listOf(real, real, real).map { register(it, "ana").andReturn().response.status }
        val unknownAnswers = listOf(unknown, unknown, unknown).map { register(it, "ana").andReturn().response.status }

        assertEquals(listOf(201, 409, 429), realAnswers)
        assertEquals(listOf(404, 404, 429), unknownAnswers)
    }

    @Test
    fun `malformed codes share one counter`() {
        repeat(4) { register("!!$it", "user$it").andExpect(status().isNotFound) }

        register("??", "user9").andExpect(status().isTooManyRequests)
    }

    @Test
    fun `a gym code over its limit gets 429 even when the gym does not exist`() {
        val code = "nosuch" + UUID.randomUUID().toString().take(6).replace("-", "")
        repeat(4) { register(code, "user$it").andExpect(status().isNotFound) }

        register(code, "user5").andExpect(status().isTooManyRequests).andExpect(jsonPath("$.code").value("REGISTRATION_RATE_LIMITED"))
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `the limit lifts once the window has passed`() {
        val code = seedGym()
        repeat(4) { register(code, "user$it").andExpect(status().isCreated) }
        register(code, "user9").andExpect(status().isTooManyRequests)

        clock.advance(Duration.ofHours(1).plusSeconds(1))

        register(code, "user9").andExpect(status().isCreated)
    }
}
