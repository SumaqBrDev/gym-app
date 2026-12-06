package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.adapter.`in`.cli.SuperadminBootstrapRunner
import com.stratai.gym.saas.shared.TenantContextHolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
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
}
