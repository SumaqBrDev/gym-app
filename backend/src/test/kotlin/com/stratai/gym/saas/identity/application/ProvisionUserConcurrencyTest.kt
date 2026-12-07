package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.adapter.out.persistence.JdbcAppUserRepository
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import com.zaxxer.hikari.HikariDataSource
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistrar
import org.springframework.transaction.support.TransactionTemplate

/**
 * Real repository that can park a caller right after it read the user. Without it the window in which two
 * retries both see the user as FAILED is a few microseconds wide and the race would never show.
 */
class ParkingUsers(private val real: JdbcAppUserRepository) : AppUserRepository by real {
    @Volatile var afterRead: (() -> Unit)? = null

    override fun findById(id: UserId): AppUser? = real.findById(id).also { afterRead?.invoke() }

    override fun findByIdForUpdate(id: UserId): AppUser? = real.findByIdForUpdate(id).also { afterRead?.invoke() }
}

/**
 * account-provisioning: two concurrent retries of one idempotency key must produce exactly one Clerk user.
 * Own class because it needs a connection pool larger than the single connection the other tests use.
 */
@Import(TestcontainersConfiguration::class, ProvisionUserConcurrencyTest.Fakes::class)
@SpringBootTest
class ProvisionUserConcurrencyTest @Autowired constructor(
    private val useCase: ProvisionUserUseCase,
    private val clerk: FakeIdentityProvider,
    private val users: ParkingUsers,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val dataSource: javax.sql.DataSource,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class Fakes {
        @Bean
        @Primary
        fun fakeIdentityProvider() = FakeIdentityProvider()

        @Bean
        @Primary
        fun parkingUsers(real: JdbcAppUserRepository) = ParkingUsers(real)

        /** Registered after the shared database properties, so it wins over their single-connection pool. */
        @Bean
        fun largerPool(): DynamicPropertyRegistrar =
            DynamicPropertyRegistrar { it.add("spring.datasource.hikari.maximum-pool-size") { "6" } }
    }

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun reset() {
        clerk.reset()
        users.afterRead = null
    }

    /** Waits for a second caller, or gives up after a short while (the fixed code never lets it arrive). */
    private fun park(barrier: CyclicBarrier) {
        try {
            barrier.await(1500, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            barrier.reset()
        }
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seedGym(): GymId {
        val code = "g" + UUID.randomUUID().toString().replace("-", "").take(8)
        return GymId(
            checkNotNull(
                asSystem {
                    jdbc.queryForObject(
                        "insert into gym (code, name, language, timezone, valid_until) " +
                            "values (?, ?, 'pt-BR', 'America/Sao_Paulo', current_date + 30) returning id",
                        UUID::class.java, code, code,
                    )
                },
            ),
        )
    }

    private fun provision(gym: GymId, key: String): ProvisionResult =
        TenantContextHolder.with(TenantContext(gym, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
            useCase.provision(ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana Silva", LocalDate.now().plusDays(30), key))
        }

    @Test
    fun `two concurrent retries of a FAILED key create exactly one Clerk user and the loser gets a replay`() {
        assertEquals(6, (dataSource as HikariDataSource).maximumPoolSize, "this class needs a pool of its own")
        val gym = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        runCatching { provision(gym, key) }
        clerk.reset()
        // Park every caller of Clerk until a second one arrives (both in flight) or two seconds pass.
        val bothInFlight = CyclicBarrier(2)
        clerk.onCreate = { park(bothInFlight) }
        // Same for the read of the user: both retries look at it before either changes it.
        val bothRead = CyclicBarrier(2)
        users.afterRead = { park(bothRead) }

        val pool = Executors.newFixedThreadPool(2)
        try {
            val start = CyclicBarrier(2)
            val results = List(2) { pool.submit<ProvisionResult> { start.await(); provision(gym, key) } }.map { it.get(15, TimeUnit.SECONDS) }

            assertEquals(1, clerk.created.size, "only one retry may call Clerk")
            assertEquals(1, results.count { it is ProvisionResult.Created })
            assertEquals(1, results.count { it is ProvisionResult.Replayed })
            assertTrue(clerk.deleted.isEmpty(), "nobody may delete the winner's Clerk user")
            val row = checkNotNull(asSystem { jdbc.queryForList("select * from app_user where gym_id = ?", gym.value) }).single()
            assertEquals("ACTIVE", row["status"])
            assertEquals(clerk.existing[clerk.created.single().third], row["clerk_user_id"], "the database holds the live Clerk id")
            assertEquals(UserStatus.ACTIVE, (results.single { it is ProvisionResult.Created } as ProvisionResult.Created).user.status)
        } finally {
            pool.shutdownNow()
        }
    }
}
