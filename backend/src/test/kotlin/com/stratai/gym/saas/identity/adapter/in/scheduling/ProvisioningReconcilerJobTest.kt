package com.stratai.gym.saas.identity.adapter.`in`.scheduling

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.application.FakeIdentityProvider
import com.stratai.gym.saas.identity.application.ProvisionUserUseCaseTest
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** The job is off unless enabled: tests must not have a background thread changing rows under them. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class ProvisioningReconcilerJobDisabledTest @Autowired constructor(private val job: ObjectProvider<ProvisioningReconcilerJob>) {
    @Test
    fun `no job exists by default in tests`() {
        assertNull(job.getIfAvailable())
    }
}

/** Design D8: the reconciler runs on its own, on a schedule, without any request. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest(properties = ["identity.reconciler.enabled=true", "identity.reconciler.interval=PT0.2S"])
class ProvisioningReconcilerJobTest @Autowired constructor(
    private val job: ObjectProvider<ProvisioningReconcilerJob>,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @Test
    fun `the scheduled job settles a stale user without being called`() {
        assertNotNull(job.getIfAvailable())
        val id = UUID.randomUUID()
        val code = "g" + id.toString().replace("-", "").take(8)
        TenantContextHolder.with(TenantContext(null, null, Role.SYSTEM)) {
            tx.executeWithoutResult {
                val gym = checkNotNull(
                    jdbc.queryForObject(
                        "insert into gym (code, name, language, timezone, valid_until) values (?, ?, 'es', 'UTC', current_date + 30) returning id",
                        UUID::class.java, code, code,
                    ),
                )
                jdbc.update(
                    "insert into app_user (id, gym_id, username, display_name, role, status, updated_at) " +
                        "values (?, ?, 'ana', 'Ana', 'TRAINER', 'FAILED', now() - interval '1 hour')",
                    id, gym,
                )
            }
        }
        clerk.existing[com.stratai.gym.saas.shared.UserId(id)] = "user_scheduled"

        val deadline = System.nanoTime() + 15_000_000_000L
        var status: String? = null
        while (System.nanoTime() < deadline && status != "ACTIVE") {
            status = TenantContextHolder.with(TenantContext(null, null, Role.SYSTEM)) {
                tx.execute { jdbc.queryForObject("select status from app_user where id = ?", String::class.java, id) }
            }
            if (status != "ACTIVE") Thread.sleep(100)
        }

        assertEquals("ACTIVE", status)
        assertTrue(clerk.lookups.any { it.value == id })
    }
}
