package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.adapter.`in`.cli.SuperadminBootstrapRunner
import com.stratai.gym.saas.identity.application.IdentityProviderMisconfiguredException
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.io.ByteArrayOutputStream
import com.zaxxer.hikari.HikariDataSource
import java.io.PrintStream
import java.sql.DriverManager
import javax.sql.DataSource
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** design D10: the superadmin has no gym, logs in as `platform_{username}` and is bootstrapped from the environment. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class BootstrapSuperadminUseCaseTest @Autowired constructor(
    private val useCase: BootstrapSuperadminUseCase,
    private val clerk: FakeIdentityProvider,
    private val events: ProvisionUserUseCaseTest.Events,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
    private val dataSource: DataSource,
) {
    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { block() } }

    private fun superadmins(): List<Map<String, Any?>> =
        checkNotNull(asSystem { jdbc.queryForList("select * from app_user where role = 'SUPERADMIN'") })

    /** The database is shared and there may be only one superadmin at a time. */
    @BeforeTest
    fun clearSuperadmins() {
        asSystem { jdbc.update("delete from app_user where role = 'SUPERADMIN'") }
    }

    @AfterTest
    fun reset() {
        clerk.reset()
        events.users.clear()
    }

    @Test
    fun `creates the superadmin in Clerk and locally with a one-time password`() {
        val result = assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))

        val (clerkUsername, clerkPassword, externalId) = clerk.created.single()
        assertEquals("platform_root", clerkUsername)
        assertEquals(result.initialPassword, clerkPassword)
        assertEquals(16, result.initialPassword.length)
        val row = superadmins().single()
        assertEquals(externalId.value, row["id"])
        assertEquals("ACTIVE", row["status"])
        assertEquals(null, row["gym_id"])
        assertEquals("root", row["username"])
        assertEquals(clerk.existing[externalId], row["clerk_user_id"])
        assertEquals(true, row["must_change_password"])
        assertFalse(row.values.any { it.toString().contains(result.initialPassword) }, "the password must not be stored")
        assertTrue(externalId in events.users)
    }

    @Test
    fun `does nothing when a superadmin already exists`() {
        assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))
        clerk.created.clear()

        assertEquals(BootstrapResult.AlreadyExists, useCase.bootstrap("other", "Someone Else"))

        assertTrue(clerk.created.isEmpty())
        assertEquals(listOf("root"), superadmins().map { it["username"] })
    }

    @Test
    fun `a Clerk outage leaves nothing behind so the command can be run again`() {
        clerk.down = true
        assertFailsWith<IdentityProviderUnavailableException> { useCase.bootstrap("root", "Platform Root") }
        assertTrue(superadmins().isEmpty())

        clerk.down = false
        assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))
        assertEquals(1, superadmins().size)
    }

    @Test
    fun `a username Clerk already holds for someone else fails without a local user`() {
        clerk.script += { CreateUserResult.UsernameTaken }

        assertFailsWith<IllegalStateException> { useCase.bootstrap("root", "Platform Root") }

        assertTrue(superadmins().isEmpty())
        assertTrue(clerk.deleted.isEmpty(), "a Clerk user that is not ours must never be deleted")
    }

    @Test
    fun `a username Clerk refuses fails with a clear message without a local user or a retry`() {
        clerk.script += { CreateUserResult.UsernameRejected }

        val failure = assertFailsWith<IllegalStateException> { useCase.bootstrap("root", "Platform Root") }

        assertTrue(failure.message.orEmpty().contains("refused the username"), failure.message)
        assertEquals(1, clerk.created.size)
        assertTrue(superadmins().isEmpty())
    }

    @Test
    fun `a Clerk instance that requires other fields surfaces its explicit message and leaves no local user`() {
        val message = "Clerk instance requires fields the platform does not send: email_address. Configure Clerk: username sign-in on, email/phone not required"
        clerk.script += { throw IdentityProviderMisconfiguredException(message) }

        val failure = assertFailsWith<IdentityProviderMisconfiguredException> { useCase.bootstrap("root", "Platform Root") }

        assertEquals(message, failure.message)
        assertTrue(superadmins().isEmpty())
    }

    @Test
    fun `a malformed username or a blank name is refused before anything is written`() {
        assertFailsWith<IllegalArgumentException> { useCase.bootstrap("Root User", "Platform Root") }
        assertFailsWith<IllegalArgumentException> { useCase.bootstrap("root", " ") }

        assertTrue(clerk.created.isEmpty())
        assertTrue(superadmins().isEmpty())
    }

    @Test
    fun `the command prints the credentials once and reports an existing superadmin without a password`() {
        val out = ByteArrayOutputStream()
        val runner = SuperadminBootstrapRunner(useCase, "root", "Platform Root").apply { this.out = PrintStream(out) }

        runner.run(DefaultApplicationArguments())
        val first = out.toString()
        val password = clerk.created.single().second
        assertTrue("platform_root" in first && password in first)

        out.reset()
        runner.run(DefaultApplicationArguments())
        assertTrue("already exists" in out.toString())
        assertFalse(password in out.toString())
    }

    @Test
    fun `the command refuses to run without its environment`() {
        assertFailsWith<IllegalStateException> { SuperadminBootstrapRunner(useCase, "", "Platform Root").run(DefaultApplicationArguments()) }
        assertFailsWith<IllegalStateException> { SuperadminBootstrapRunner(useCase, "root", "").run(DefaultApplicationArguments()) }
        assertTrue(superadmins().isEmpty())
    }

    /** A superadmin row last touched [minutesAgo] minutes ago, as a crashed or failed earlier run leaves it. */
    private fun seedSuperadmin(status: String, minutesAgo: Int): UserId {
        val id = UUID.randomUUID()
        asSystem {
            jdbc.update(
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password, updated_at) " +
                    "values (?, null, 'root', 'Root', 'SUPERADMIN', ?, true, now() - make_interval(mins => ?))",
                id, status, minutesAgo,
            )
        }
        return UserId(id)
    }

    /** A trainer of a new gym, optionally already linked to a Clerk user. */
    private fun seedTrainer(clerkId: String?): UserId {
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
                "insert into app_user (id, gym_id, username, display_name, role, status, must_change_password, clerk_user_id) " +
                    "values (?, ?, 'ana', 'Ana', 'TRAINER', 'ACTIVE', true, ?)",
                id, gym, clerkId,
            )
        }
        return UserId(id)
    }

    @Test
    fun `a Clerk orphan of an earlier failed run is deleted and the creation retried once`() {
        val orphanOwner = UserId(UUID.randomUUID())
        clerk.held["platform_root"] = ProviderUser("user_orphan", orphanOwner.toString())

        assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))

        assertEquals(listOf("user_orphan"), clerk.deleted.toList())
        assertEquals(2, clerk.created.size, "one refused attempt and one retry")
        assertEquals(1, superadmins().size)
    }

    @Test
    fun `a Clerk user that belongs to a local user or is not tagged is never deleted`() {
        seedTrainer(clerkId = "user_owned")
        val tagged = seedTrainer(clerkId = null)
        val cases = listOf(
            ProviderUser("user_owned", UUID.randomUUID().toString()),
            ProviderUser("user_live", tagged.toString()),
            ProviderUser("user_untagged", null),
            ProviderUser("user_foreign", "not-a-uuid"),
        )
        for (case in cases) {
            clerk.reset()
            clerk.held["platform_root"] = case

            assertFailsWith<IllegalStateException>(case.providerUserId) { useCase.bootstrap("root", "Platform Root") }

            assertTrue(clerk.deleted.isEmpty(), "${case.providerUserId} must never be deleted")
            assertTrue(superadmins().isEmpty())
        }
    }

    @Test
    fun `an orphan that cannot be deleted fails the run without a local user so it can be rerun`() {
        clerk.held["platform_root"] = ProviderUser("user_orphan", UUID.randomUUID().toString())
        clerk.deleteDown = true

        assertFailsWith<IdentityProviderUnavailableException> { useCase.bootstrap("root", "Platform Root") }

        assertTrue(superadmins().isEmpty())
    }

    @Test
    fun `when its own Clerk user cannot be deleted the local row stays FAILED and the message says to rerun`() {
        // A concurrent change of the row makes the final link lose its fence, which forces the cleanup.
        clerk.onCreate = { asSystem { jdbc.update("update app_user set version = version + 1 where role = 'SUPERADMIN'") } }
        clerk.deleteDown = true

        val failure = assertFailsWith<IllegalStateException> { useCase.bootstrap("root", "Platform Root") }

        assertTrue("rerun" in failure.message.orEmpty(), failure.message)
        assertEquals("FAILED", superadmins().single()["status"])
        assertFalse(failure.message.orEmpty().contains(clerk.created.single().second), "the password must not leak")

        // After the pending timeout the next run cleans up both sides and succeeds.
        clerk.onCreate = null
        clerk.deleteDown = false
        asSystem { jdbc.update("update app_user set updated_at = now() - interval '1 hour' where role = 'SUPERADMIN'") }
        assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))
        assertEquals(1, superadmins().size)
        assertEquals("ACTIVE", superadmins().single()["status"])
    }

    @Test
    fun `a stale PENDING or FAILED superadmin is cleaned up with its Clerk user and the bootstrap proceeds`() {
        for (status in listOf("PENDING", "FAILED")) {
            clerk.reset()
            asSystem { jdbc.update("delete from app_user where role = 'SUPERADMIN'") }
            val stale = seedSuperadmin(status, minutesAgo = 60)
            clerk.existing[stale] = "user_stale"

            val result = assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))

            assertEquals(listOf("user_stale"), clerk.deleted.toList(), status)
            val row = superadmins().single()
            assertEquals(result.user.id.value, row["id"])
            assertEquals("ACTIVE", row["status"])
        }
    }

    @Test
    fun `a stale superadmin without a Clerk user is simply removed`() {
        seedSuperadmin("PENDING", minutesAgo = 60)

        assertIs<BootstrapResult.Created>(useCase.bootstrap("root", "Platform Root"))

        assertTrue(clerk.deleted.isEmpty())
        assertEquals(1, superadmins().size)
    }

    @Test
    fun `a fresh PENDING or FAILED superadmin means a bootstrap is in progress or failed and nothing is created`() {
        for (status in listOf("PENDING", "FAILED")) {
            clerk.reset()
            asSystem { jdbc.update("delete from app_user where role = 'SUPERADMIN'") }
            seedSuperadmin(status, minutesAgo = 0)

            val result = assertIs<BootstrapResult.InProgress>(useCase.bootstrap("other", "Someone Else"), status)

            assertTrue(result.retryAfter.toMillis() > 0)
            assertTrue(clerk.created.isEmpty() && clerk.deleted.isEmpty() && clerk.lookups.isEmpty())
            assertEquals(listOf("root"), superadmins().map { it["username"] })
        }
    }

    @Test
    fun `the bootstrap waits for the advisory lock so two runs never both look and then both insert`() {
        // The test pool has one connection, so the lock is held on a separate raw connection.
        val pool = dataSource as HikariDataSource
        val executor = Executors.newSingleThreadExecutor()
        DriverManager.getConnection(pool.jdbcUrl, pool.username, pool.password).use { holder ->
            holder.autoCommit = false
            holder.createStatement().use { it.execute("select pg_advisory_xact_lock($SUPERADMIN_BOOTSTRAP_LOCK)") }
            try {
                val run = executor.submit<BootstrapResult> { useCase.bootstrap("root", "Platform Root") }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
                var waiting = 0
                while (waiting == 0 && System.nanoTime() < deadline) {
                    waiting = holder.createStatement().use { st ->
                        st.executeQuery("select count(*) from pg_locks where locktype = 'advisory' and not granted").use { rs -> rs.next(); rs.getInt(1) }
                    }
                    if (waiting == 0) Thread.sleep(20)
                }
                assertEquals(1, waiting, "the run must be queued on the lock")
                assertFalse(run.isDone)
                assertTrue(clerk.created.isEmpty())
                holder.commit()
                assertIs<BootstrapResult.Created>(run.get(30, TimeUnit.SECONDS))
            } finally {
                executor.shutdownNow()
            }
        }
        assertEquals(1, superadmins().size)
    }

    @Test
    fun `two simultaneous bootstraps leave exactly one superadmin`() {
        repeat(5) { round ->
            asSystem { jdbc.update("delete from app_user where role = 'SUPERADMIN'") }
            clerk.reset()
            val barrier = CyclicBarrier(2)
            val executor = Executors.newFixedThreadPool(2)
            try {
                val runs = listOf("alpha$round", "bravo$round").map { name ->
                    executor.submit<BootstrapResult> { barrier.await(); useCase.bootstrap(name, "Platform Root") }
                }
                val results = runs.map { it.get(60, TimeUnit.SECONDS) }

                assertEquals(1, results.count { it is BootstrapResult.Created }, results.toString())
                assertEquals(1, superadmins().size)
                assertEquals(1, clerk.created.size)
            } finally {
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun `the command reports a bootstrap in progress with its own message and exit code 2`() {
        seedSuperadmin("PENDING", minutesAgo = 0)
        val out = ByteArrayOutputStream()
        val runner = SuperadminBootstrapRunner(useCase, "root", "Platform Root").apply { this.out = PrintStream(out) }

        runner.run(DefaultApplicationArguments())

        assertTrue("bootstrap in progress or failed; retry after" in out.toString(), out.toString())
        assertFalse("already exists" in out.toString())
        assertEquals(2, runner.getExitCode())
    }

    @Test
    fun `the command exits 0 after creating and after finding an existing superadmin`() {
        val runner = SuperadminBootstrapRunner(useCase, "root", "Platform Root").apply { this.out = PrintStream(ByteArrayOutputStream()) }

        runner.run(DefaultApplicationArguments())
        assertEquals(0, runner.getExitCode())
        runner.run(DefaultApplicationArguments())
        assertEquals(0, runner.getExitCode())
    }
}
