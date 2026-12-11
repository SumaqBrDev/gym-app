package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** account-provisioning: Atomic provisioning (stuck PENDING/FAILED users are settled); design D8 reconciler. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class ReconcileProvisioningUseCaseTest @Autowired constructor(
    private val useCase: ReconcileProvisioningUseCase,
    private val users: AppUserRepository,
    private val publisher: ApplicationEventPublisher,
    private val clerk: FakeIdentityProvider,
    private val events: ProvisionUserUseCaseTest.Events,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    /** The database is shared with other tests; whatever stuck users they left would be picked up by these runs. */
    @BeforeTest
    fun clearStuckUsers() {
        asSystem {
            jdbc.update("delete from member_profile where user_id in (select id from app_user where status in ('PENDING', 'FAILED'))")
            jdbc.update("delete from app_user where status in ('PENDING', 'FAILED')")
        }
    }

    @AfterTest
    fun reset() {
        clerk.reset()
        events.users.clear()
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    /** A gym with one user in [status] last touched [minutesAgo] minutes ago, claiming a key like a real request does. */
    private fun seedUser(status: String, minutesAgo: Long, clerkId: String? = null, origin: String = "ADMIN"): UserId {
        val id = UUID.randomUUID()
        val code = "g" + id.toString().replace("-", "").take(8)
        asSystem {
            val gym = checkNotNull(
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) " +
                        "values (?, ?, 'pt-BR', 'America/Sao_Paulo', current_date + 30) returning id",
                    UUID::class.java, code, code,
                ),
            )
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password, updated_at, clerk_user_id, origin) " +
                    "values (?, ?, 'ana', 'Ana', ?, ?, true, now() - make_interval(mins => ?), ?, ?)",
                id, gym, if (origin == "SELF") "MEMBER" else "TRAINER", status, minutesAgo.toInt(), clerkId, origin,
            )
            jdbc.update("insert into idempotency_key (gym_id, key, fingerprint, user_id) values (?, ?, 'f', ?)", gym, "key-$id", id)
        }
        return UserId(id)
    }

    private fun row(id: UserId): Map<String, Any?>? =
        asSystem { jdbc.queryForList("select * from app_user where id = ?", id.value) }?.singleOrNull()

    private fun keys(id: UserId): Int = checkNotNull(asSystem { jdbc.queryForObject("select count(*) from idempotency_key where user_id = ?", Int::class.java, id.value) })

    private fun reconciler(batchSize: Int = 50) =
        ReconcileProvisioningUseCase(users, clerk, publisher, tx, Duration.ofMinutes(5), batchSize)

    @Test
    fun `a stale FAILED user whose Clerk user exists is linked and activated`() {
        val id = seedUser("FAILED", minutesAgo = 10)
        clerk.existing[id] = "user_found"

        val report = reconciler().reconcile()

        assertEquals(1, report.linked)
        val row = checkNotNull(row(id))
        assertEquals("ACTIVE", row["status"])
        assertEquals("user_found", row["clerk_user_id"])
        assertEquals(true, row["must_change_password"])
        assertTrue(id in events.users, "UserChanged must be published when the reconciler moves a user out of FAILED")
    }

    @Test
    fun `a stale SELF row in PENDING or FAILED is settled to AWAITING_APPROVAL and never ACTIVE`() {
        for (stuck in listOf("PENDING", "FAILED")) {
            val id = seedUser(stuck, minutesAgo = 10, origin = "SELF")
            clerk.existing[id] = "user_self_$stuck"

            val report = reconciler().reconcile()

            assertEquals(1, report.linked, stuck)
            val row = checkNotNull(row(id))
            assertEquals("AWAITING_APPROVAL", row["status"], "a crashed self-registration must wait for approval ($stuck)")
            assertEquals("user_self_$stuck", row["clerk_user_id"])
            assertEquals(false, row["must_change_password"], "the member chose the password")
            assertNull(row["approved_at"])
            assertTrue(id in events.users)
        }
    }

    @Test
    fun `a stale PENDING user without a Clerk user is removed and its idempotency key is freed`() {
        val id = seedUser("PENDING", minutesAgo = 10)

        val report = reconciler().reconcile()

        assertEquals(1, report.removed)
        assertNull(row(id))
        assertEquals(0, keys(id))
        assertTrue(clerk.deleted.isEmpty(), "there was no Clerk user to delete")
        assertTrue(id in events.users, "UserChanged must be published when the reconciler removes a user")
    }

    @Test
    fun `users that are fresh or not in a stuck state are left alone`() {
        val fresh = seedUser("PENDING", minutesAgo = 1)
        val active = seedUser("ACTIVE", minutesAgo = 60, clerkId = "user_active")

        val report = reconciler().reconcile()

        assertEquals(0, report.linked + report.removed + report.failed)
        assertEquals("PENDING", row(fresh)?.get("status"))
        assertEquals("ACTIVE", row(active)?.get("status"))
        assertTrue(clerk.lookups.isEmpty())
    }

    @Test
    fun `a stale superadmin is never touched because the bootstrap command owns it`() {
        val id = UUID.randomUUID()
        asSystem {
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password, updated_at) " +
                    "values (?, null, 'root', 'Root', 'SUPERADMIN', 'PENDING', true, now() - interval '1 hour')",
                id,
            )
        }

        val report = reconciler().reconcile()

        assertEquals(ReconcileReport(), report)
        assertEquals("PENDING", row(UserId(id))?.get("status"))
        assertTrue(clerk.lookups.isEmpty())
    }

    @Test
    fun `a Clerk outage stops the run and leaves the user FAILED for a later run`() {
        val first = seedUser("PENDING", minutesAgo = 20)
        seedUser("PENDING", minutesAgo = 10)
        clerk.lookupDown = true

        val report = reconciler().reconcile()

        assertTrue(report.stoppedEarly)
        assertEquals(listOf(first), clerk.lookups.toList(), "the second user must not be tried while Clerk is down")
        assertEquals("FAILED", row(first)?.get("status"))
        assertFalse(report.linked + report.removed > 0)
    }

    @Test
    fun `one user that cannot be settled does not stop the others`() {
        val broken = seedUser("FAILED", minutesAgo = 20)
        val healthy = seedUser("FAILED", minutesAgo = 10)
        seedUser("ACTIVE", minutesAgo = 60, clerkId = "user_taken")
        clerk.existing[broken] = "user_taken" // already linked to somebody else: the unique constraint refuses it
        clerk.existing[healthy] = "user_ok"

        val report = reconciler().reconcile()

        assertEquals(1, report.failed)
        assertEquals(1, report.linked)
        assertEquals("FAILED", row(broken)?.get("status"))
        assertEquals("ACTIVE", row(healthy)?.get("status"))
    }

    @Test
    fun `a request that took the user over meanwhile wins and the reconciler changes nothing`() {
        val id = seedUser("FAILED", minutesAgo = 10)
        clerk.existing[id] = "user_found"
        clerk.onFind = { asSystem { jdbc.update("update app_user set version = version + 1 where id = ?", id.value) } }

        val report = reconciler().reconcile()

        assertEquals(1, report.skipped)
        assertEquals("PENDING", row(id)?.get("status"))
        assertNull(row(id)?.get("clerk_user_id"))
    }

    @Test
    fun `a run handles at most one batch`() {
        val ids = listOf(30L, 20L, 10L).map { seedUser("PENDING", minutesAgo = it) }

        val report = reconciler(batchSize = 2).reconcile()

        assertEquals(2, report.removed)
        assertNull(row(ids[0]))
        assertNull(row(ids[1]))
        assertEquals("PENDING", row(ids[2])?.get("status"), "the newest stuck user waits for the next run")
    }
}
