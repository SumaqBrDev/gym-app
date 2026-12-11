package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate

/** member-self-registration: Public registration request, Uniform registration refusal, Crashed registration never becomes active. */
@ExtendWith(OutputCaptureExtension::class)
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class RegisterMemberUseCaseTest @Autowired constructor(
    private val useCase: RegisterMemberUseCase,
    private val clerk: FakeIdentityProvider,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun reset() = clerk.reset()

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun seedGym(
        enabled: Boolean = true,
        status: String = "ACTIVE",
        validUntil: String = "current_date + 30",
        timezone: String = "America/Sao_Paulo",
    ): Pair<GymId, String> {
        val code = "g" + UUID.randomUUID().toString().replace("-", "").take(8)
        val id = asSystem {
            jdbc.queryForObject(
                "insert into gym (code, name, language, timezone, valid_until, status, member_self_registration) " +
                    "values (?, ?, 'pt-BR', ?, $validUntil, ?, ?) returning id",
                UUID::class.java, code, code, timezone, status, enabled,
            )
        }
        return GymId(checkNotNull(id)) to code
    }

    private fun command(code: String, username: String = "ana", key: String = UUID.randomUUID().toString(), password: String = "my-own-passphrase") =
        RegisterMemberCommand(gymCode = code, username = username, displayName = "Ana Silva", password = password, idempotencyKey = key)

    private fun rows(gym: GymId): List<Map<String, Any?>> =
        checkNotNull(asSystem { jdbc.queryForList("select a.*, m.membership_valid_until from app_user a left join member_profile m on m.user_id = a.id where a.gym_id = ?", gym.value) })

    @Test
    fun `a registration creates a member awaiting approval with the member's own password and a placeholder date`() {
        val tz = "Pacific/Kiritimati"
        val (gym, code) = seedGym(timezone = tz)

        val result = assertIs<RegistrationResult.Registered>(useCase.register(command(code)))

        assertEquals(UserStatus.AWAITING_APPROVAL, result.user.status)
        assertEquals(Role.MEMBER, result.user.role)
        assertEquals(UserOrigin.SELF, result.user.origin)
        assertFalse(result.user.mustChangePassword)
        val row = rows(gym).single()
        assertEquals("AWAITING_APPROVAL", row["status"])
        assertEquals(false, row["must_change_password"])
        assertNull(row["approved_at"])
        assertEquals(LocalDate.now(ZoneId.of(tz)), (row["membership_valid_until"] as java.sql.Date).toLocalDate())
        assertEquals("${code}_ana", clerk.created.single().first)
        assertEquals("my-own-passphrase", clerk.created.single().second)
    }

    @Test
    fun `the code is matched ignoring case and surrounding spaces and the username is normalised`() {
        val (gym, code) = seedGym()

        assertIs<RegistrationResult.Registered>(useCase.register(command(" ${code.uppercase()} ", username = " Ana ")))

        assertEquals("ana", rows(gym).single()["username"])
    }

    @Test
    fun `the same key replays the registration without a second Clerk call`() {
        val (gym, code) = seedGym()
        val key = UUID.randomUUID().toString()
        val first = assertIs<RegistrationResult.Registered>(useCase.register(command(code, key = key)))

        val second = assertIs<RegistrationResult.Replayed>(useCase.register(command(code, key = key)))

        assertEquals(first.user.id, second.user.id)
        assertEquals(1, clerk.created.size)
        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `an unknown code, a gym with the flag off, an inactive gym and an expired gym are refused identically`() {
        val (flagOffGym, flagOff) = seedGym(enabled = false)
        val (inactiveGym, inactive) = seedGym(status = "INACTIVE")
        val (expiredGym, expired) = seedGym(validUntil = "current_date - 2")
        val refusals = listOf("nosuchgym", flagOff, inactive, expired, "!!").map { code ->
            assertFailsWith<RegistrationUnavailableException> { useCase.register(command(code)) }
        }

        assertEquals(1, refusals.map { it.message }.toSet().size, "the message must not tell the causes apart")
        assertEquals(1, refusals.map { it.javaClass }.toSet().size)
        assertTrue(clerk.created.isEmpty(), "a refusal is decided before any Clerk call")
        listOf(flagOffGym, inactiveGym, expiredGym).forEach { assertTrue(rows(it).isEmpty()) }
    }

    @Test
    fun `a password outside 8 to 128 characters is refused before anything is written`() {
        val (gym, code) = seedGym()

        assertFailsWith<ProvisioningException.Invalid> { useCase.register(command(code, password = "short")) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.register(command(code, password = "x".repeat(129))) }

        assertTrue(clerk.created.isEmpty())
        assertTrue(rows(gym).isEmpty())
    }

    @Test
    fun `a Clerk password rejection is reported to the member and leaves nothing behind`() {
        val (gym, code) = seedGym()
        clerk.script += { CreateUserResult.PasswordRejected }

        assertFailsWith<ProvisioningException.PasswordRejected> { useCase.register(command(code)) }

        assertEquals(1, clerk.created.size)
        assertTrue(rows(gym).isEmpty())
    }

    @Test
    fun `an existing username in any status is a conflict`() {
        val (gym, code) = seedGym()
        useCase.register(command(code, username = "ana"))
        asSystem { jdbc.update("update app_user set status = 'REJECTED' where gym_id = ?", gym.value) }

        assertFailsWith<ProvisioningException.UsernameTaken> { useCase.register(command(code, username = "Ana")) }

        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `a registration of one gym is invisible to another gym`() {
        val (gymA, codeA) = seedGym()
        val (gymB, _) = seedGym()
        useCase.register(command(codeA))

        val seenByB = TenantContextHolder.with(TenantContext(gymB, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
            tx.execute { jdbc.queryForObject("select count(*) from app_user where gym_id = ?", Int::class.java, gymA.value) }
        }
        val seenByA = TenantContextHolder.with(TenantContext(gymA, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
            tx.execute { jdbc.queryForObject("select count(*) from app_user where gym_id = ?", Int::class.java, gymA.value) }
        }

        assertEquals(0, seenByB)
        assertEquals(1, seenByA)
        assertTrue(rows(gymB).isEmpty())
    }

    @Test
    fun `the command never prints the password`() {
        val text = command("fitcentral", password = "my-own-passphrase").toString()

        assertFalse(text.contains("my-own-passphrase"))
        assertTrue(text.contains("fitcentral"))
    }

    @Test
    fun `invalid input gets the same Invalid answer for an unknown gym and an available one`() {
        val (_, code) = seedGym()
        val badInputs = listOf<(String) -> RegisterMemberCommand>(
            { c -> command(c, password = "short") },
            { c -> command(c, username = "a b") },
            { c -> command(c).copy(displayName = "  ") },
        )

        badInputs.forEach { build ->
            val unknown = assertFailsWith<ProvisioningException.Invalid> { useCase.register(build("nosuchgym")) }
            val available = assertFailsWith<ProvisioningException.Invalid> { useCase.register(build(code)) }
            assertEquals(unknown.message, available.message)
        }
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `the supplied password never reaches the logs or an exception message`(output: CapturedOutput) {
        val secret = "zq-secret-passphrase-9917"
        val (_, code) = seedGym()
        val messages = mutableListOf<String?>()

        useCase.register(command(code, username = "okay", password = secret))
        clerk.script += { CreateUserResult.PasswordRejected }
        messages += assertFailsWith<ProvisioningException.PasswordRejected> { useCase.register(command(code, username = "rejected", password = secret)) }.message
        messages += assertFailsWith<ProvisioningException.Invalid> { useCase.register(command(code, username = "a b", password = secret)) }.message

        assertFalse(messages.any { it.orEmpty().contains(secret) })
        assertFalse(secret in output.all, "the password must not be logged")
    }
}
