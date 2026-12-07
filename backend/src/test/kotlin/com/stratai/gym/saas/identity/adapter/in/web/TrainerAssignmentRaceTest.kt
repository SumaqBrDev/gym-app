package com.stratai.gym.saas.identity.adapter.`in`.web

import com.github.tomakehurst.wiremock.WireMockServer
import com.stratai.gym.saas.TestJwts
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.zaxxer.hikari.HikariDataSource
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistrar
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.transaction.support.TransactionTemplate

/**
 * An assignment that runs while the trainer is being deactivated never leaves a member with a deactivated trainer
 * (account-provisioning: Member assignment and validity). Own class because it needs a connection pool larger than
 * the single connection the other tests use.
 */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class, TrainerAssignmentRaceTest.LargerPool::class)
@AutoConfigureMockMvc
@SpringBootTest
class TrainerAssignmentRaceTest @Autowired constructor(
    private val mvc: MockMvc,
    private val jwks: WireMockServer,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val dataSource: javax.sql.DataSource,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class LargerPool {
        /** Registered after the shared database properties, so it wins over their single-connection pool. */
        @Bean
        fun largerPool(): DynamicPropertyRegistrar = DynamicPropertyRegistrar { it.add("spring.datasource.hikari.maximum-pool-size") { "6" } }
    }

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seed(sql: String, vararg args: Any?): UUID = checkNotNull(asSystem { jdbc.queryForObject(sql, UUID::class.java, *args) })

    @Test
    fun `an assignment racing a trainer deactivation waits for it and is then refused`() {
        assertEquals(6, (dataSource as HikariDataSource).maximumPoolSize, "this class needs a pool of its own")
        val suffix = UUID.randomUUID().toString().replace("-", "").take(8)
        val gym = seed("insert into gym (code, name, language, timezone, valid_until) values (?, 'Gym', 'en', 'UTC', current_date + 30) returning id", "r$suffix")
        fun user(role: String, name: String, clerkId: String) = seed(
            "insert into app_user (gym_id, clerk_user_id, username, display_name, role, status) values (?, ?, ?, 'Ana', ?, 'ACTIVE') returning id",
            gym, clerkId, name, role,
        )
        user("GYM_ADMIN", "admin$suffix", "clerk_admin$suffix")
        val trainer = user("TRAINER", "trainer$suffix", "clerk_trainer$suffix")
        val member = user("MEMBER", "member$suffix", "clerk_member$suffix")
        asSystem { jdbc.update("insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, current_date + 30)", member, gym) }
        val token = TestJwts.token(jwks.baseUrl(), subject = "clerk_admin$suffix")
        val executor = Executors.newSingleThreadExecutor()

        try {
            // The deactivation holds the trainer's row; the assignment must wait for it and then see the trainer DISABLED.
            val request = asSystem {
                jdbc.queryForObject("select id from app_user where id = ? for update", UUID::class.java, trainer)
                val pending = executor.submit<Int> {
                    mvc.perform(
                        put("/members/$member/trainer").header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                            .contentType(MediaType.APPLICATION_JSON).content("""{"trainerId":"$trainer"}"""),
                    ).andReturn().response.status
                }
                // Release the row only once the request is really blocked on it.
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
                while (jdbc.queryForObject("select count(*) from pg_locks where not granted", Int::class.java) == 0) {
                    check(System.nanoTime() < deadline && !pending.isDone) { "the assignment never waited for the trainer row (done=${pending.isDone})" }
                    Thread.onSpinWait()
                }
                jdbc.update("update app_user set status = 'DISABLED', version = version + 1 where id = ?", trainer)
                pending
            }

            assertEquals(400, checkNotNull(request).get(30, TimeUnit.SECONDS))
            assertEquals(null, asSystem { jdbc.queryForObject("select trainer_id from member_profile where user_id = ?", UUID::class.java, member) })
        } finally {
            executor.shutdownNow()
        }
    }
}
