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
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** member-self-registration: Pending request purge; design D14. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest
class PurgeRegistrationsUseCaseTest @Autowired constructor(
    private val users: AppUserRepository,
    private val publisher: ApplicationEventPublisher,
    private val clerk: FakeIdentityProvider,
    private val events: ProvisionUserUseCaseTest.Events,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    /** The database is shared with other tests; whatever expired requests they left would be purged by these runs. */
    @BeforeTest
    fun clearOldRequests() {
        asSystem {
            jdbc.update("delete from member_profile where user_id in (select id from app_user where origin = 'SELF' and created_at < now() - interval '1 day')")
            jdbc.update("delete from app_user where origin = 'SELF' and created_at < now() - interval '1 day'")
        }
    }

    @AfterTest
    fun reset() {
        clerk.reset()
        events.users.clear()
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun purger(batchSize: Int = 50) = PurgeRegistrationsUseCase(users, clerk, publisher, tx, Duration.ofDays(14), batchSize)

    /** A gym with one self-registered member in [status] created [daysAgo] days ago. */
    private fun seed(status: String, daysAgo: Long, origin: String = "SELF"): Pair<UserId, String> {
        val id = UUID.randomUUID()
        val clerkId = "user_$id"
        asSystem {
            val gym = checkNotNull(
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) values (?, 'Gym', 'en', 'UTC', current_date + 30) returning id",
                    UUID::class.java, "g" + id.toString().replace("-", "").take(8),
                ),
            )
            jdbc.update(
                "insert into app_user (id, gym_id, clerk_user_id, username, display_name, role, status, origin, created_at, approved_at) " +
                    "values (?, ?, ?, 'ana', 'Ana', 'MEMBER', ?, ?, now() - make_interval(days => ?), case when ? = 'ACTIVE' then now() end)",
                id, gym, clerkId, status, origin, daysAgo.toInt(), status,
            )
            jdbc.update("insert into member_profile (user_id, gym_id, membership_valid_until) values (?, ?, current_date)", id, gym)
            jdbc.update("insert into idempotency_key (gym_id, key, fingerprint, user_id) values (?, ?, 'f', ?)", gym, "key-$id", id)
        }
        return UserId(id) to clerkId
    }

    private fun exists(id: UserId) = asSystem { jdbc.queryForObject("select count(*) from app_user where id = ?", Int::class.java, id.value) } == 1

    private fun keys(id: UserId) = asSystem { jdbc.queryForObject("select count(*) from idempotency_key where user_id = ?", Int::class.java, id.value) }

    @Test
    fun `a request pending for more than 14 days is deleted locally and then in Clerk`() {
        val (id, clerkId) = seed("AWAITING_APPROVAL", daysAgo = 15)
        var rowGoneWhenClerkDeleted: Boolean? = null
        clerk.onDelete = { rowGoneWhenClerkDeleted = !exists(id) }

        val report = purger().purge()

        assertEquals(1, report.purged)
        assertFalse(exists(id))
        assertEquals(0, keys(id))
        assertEquals(listOf(clerkId), clerk.deleted.toList())
        assertEquals(true, rowGoneWhenClerkDeleted, "the local row must be gone before Clerk is called")
        assertTrue(id in events.users, "UserChanged evicts the principal cache")
    }

    @Test
    fun `a recent request, a rejected one and a user created by an admin are kept`() {
        val recent = seed("AWAITING_APPROVAL", daysAgo = 13)
        val rejected = seed("REJECTED", daysAgo = 30)
        val adminCreated = seed("AWAITING_APPROVAL", daysAgo = 30, origin = "ADMIN")
        val active = seed("ACTIVE", daysAgo = 30)

        val report = purger().purge()

        assertEquals(0, report.purged)
        for ((id, _) in listOf(recent, rejected, adminCreated, active)) assertTrue(exists(id))
        assertTrue(clerk.deleted.isEmpty())
    }

    @Test
    fun `a Clerk user that is already gone does not stop the purge`() {
        val (id, _) = seed("AWAITING_APPROVAL", daysAgo = 20)

        val report = purger().purge()

        assertEquals(1, report.purged)
        assertFalse(exists(id))
    }

    @Test
    fun `a Clerk failure still removes the row and logs the orphan with ids only`(output: CapturedOutput) {
        val (id, _) = seed("AWAITING_APPROVAL", daysAgo = 20)
        clerk.deleteDown = true

        val report = purger().purge()

        assertEquals(1, report.purged)
        assertEquals(1, report.orphaned)
        assertFalse(exists(id))
        assertTrue(output.out.contains("identity.registration.purge.orphan"))
        assertTrue(output.out.contains(id.toString()))
    }

    @Test
    fun `any failure of the Clerk call, not only an outage, still counts as an orphan and the run goes on`(output: CapturedOutput) {
        val (first, _) = seed("AWAITING_APPROVAL", daysAgo = 20)
        val (second, _) = seed("AWAITING_APPROVAL", daysAgo = 21)
        clerk.onDelete = { throw IllegalStateException("boom with secret") }

        val report = purger().purge()

        assertEquals(2, report.purged)
        assertEquals(2, report.orphaned)
        assertEquals(0, report.failed)
        assertFalse(exists(first))
        assertFalse(exists(second))
        assertTrue(output.out.contains("identity.registration.purge.orphan"))
        assertFalse(output.out.contains("secret"))
    }

    @Test
    fun `a request rejected while the run looked at it is left alone`() {
        val (id, _) = seed("AWAITING_APPROVAL", daysAgo = 20)
        val racing = object : AppUserRepository by users {
            override fun findExpiredRegistrationIds(olderThan: Duration, limit: Int) = users.findExpiredRegistrationIds(olderThan, limit).also {
                jdbc.update("update app_user set status = 'REJECTED', version = version + 1 where id = ?", id.value)
            }
        }

        val report = PurgeRegistrationsUseCase(racing, clerk, publisher, tx, Duration.ofDays(14), 50).purge()

        assertEquals(0, report.purged)
        assertTrue(exists(id))
        assertTrue(clerk.deleted.isEmpty())
    }

    @Test
    fun `one run is bounded by the batch size and a repeat finishes the rest`() {
        val first = seed("AWAITING_APPROVAL", daysAgo = 20)
        val second = seed("AWAITING_APPROVAL", daysAgo = 21)

        assertEquals(1, purger(batchSize = 1).purge().purged)
        assertEquals(1, purger(batchSize = 1).purge().purged)

        assertFalse(exists(first.first))
        assertFalse(exists(second.first))
    }
}
