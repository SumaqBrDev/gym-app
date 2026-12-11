package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate

/** Scripted stand-in for Clerk that records what the use case asked of it. */
class FakeIdentityProvider : IdentityProvider {
    val created = CopyOnWriteArrayList<Triple<String, String, UserId>>()
    val deleted = CopyOnWriteArrayList<String>()
    val script = ArrayDeque<() -> CreateUserResult>()
    val existing = ConcurrentHashMap<UserId, String>()
    @Volatile var down = false

    /** Runs inside every `createUser` call, after it is recorded; concurrency tests park callers here. */
    @Volatile var onCreate: (() -> Unit)? = null

    override fun createUser(username: String, password: String, externalId: UserId): CreateUserResult {
        created += Triple(username, password, externalId)
        onCreate?.invoke()
        if (down) throw IdentityProviderUnavailableException("down")
        val result = script.removeFirstOrNull()?.invoke()
            ?: if (held.containsKey(username)) CreateUserResult.UsernameTaken else CreateUserResult.Created("user_${UUID.randomUUID()}")
        if (result is CreateUserResult.Created) existing[externalId] = result.providerUserId
        return result
    }

    /** Every external id looked up, in order. */
    val lookups = CopyOnWriteArrayList<UserId>()

    /** Makes only the lookup fail, so a test can let creation work and the reconciler see an outage. */
    @Volatile var lookupDown = false

    /** Runs inside every lookup before it answers; race tests slip a concurrent request in here. */
    @Volatile var onFind: (() -> Unit)? = null

    override fun findByExternalId(externalId: UserId): String? {
        lookups += externalId
        onFind?.invoke()
        if (lookupDown) throw IdentityProviderUnavailableException("down")
        return existing[externalId]
    }

    /** Users Clerk holds that nobody here created through the fake (an orphan of an earlier run), by username. */
    val held = ConcurrentHashMap<String, ProviderUser>()

    /** Every username looked up, in order. */
    val usernameLookups = CopyOnWriteArrayList<String>()

    /** Makes only the deletion fail, so a test can let creation work and cleanup break. */
    @Volatile var deleteDown = false

    override fun findByUsername(username: String): ProviderUser? {
        usernameLookups += username
        if (lookupDown) throw IdentityProviderUnavailableException("down")
        return held[username]
    }

    /** Runs inside every `deleteUser` call after it is recorded; tests change the local rows here to simulate a concurrent request. */
    @Volatile var onDelete: (() -> Unit)? = null

    override fun deleteUser(providerUserId: String) {
        deleted += providerUserId
        onDelete?.invoke()
        if (deleteDown) throw IdentityProviderUnavailableException("down")
        existing.values.remove(providerUserId)
        held.values.removeIf { it.providerUserId == providerUserId }
    }

    /** Every provider id banned through [banUser], in order. */
    val banned = CopyOnWriteArrayList<String>()

    /** What [banUser] answers; set to throw by [banDown]. */
    @Volatile var banResult = BanResult.Banned
    @Volatile var banDown = false

    override fun banUser(providerUserId: String): BanResult {
        banned += providerUserId
        if (banDown) throw IdentityProviderUnavailableException("down")
        return banResult
    }

    /** Every password set through [updatePassword], in order, as (provider id, password). */
    val updates = CopyOnWriteArrayList<Pair<String, String>>()
    val updateScript = ArrayDeque<UpdatePasswordResult>()

    /** Every password checked through [verifyPassword], as (provider id, password). */
    val verifications = CopyOnWriteArrayList<Pair<String, String>>()

    /** The password [verifyPassword] accepts; null accepts any, as for a user whose current password is whatever the test sends. */
    @Volatile var currentPassword: String? = null

    override fun verifyPassword(providerUserId: String, password: String): Boolean {
        verifications += providerUserId to password
        if (down) throw IdentityProviderUnavailableException("down")
        return currentPassword?.let { it == password } ?: true
    }

    /** Runs inside every `updatePassword` call before it answers; race tests slip a concurrent request in here. */
    @Volatile var onUpdate: (() -> Unit)? = null

    override fun updatePassword(providerUserId: String, password: String): UpdatePasswordResult {
        onUpdate?.invoke()
        updates += providerUserId to password
        if (down) throw IdentityProviderUnavailableException("down")
        return updateScript.removeFirstOrNull() ?: UpdatePasswordResult.Updated
    }

    fun reset() {
        created.clear(); deleted.clear(); script.clear(); existing.clear(); down = false; onCreate = null
        lookups.clear(); lookupDown = false; onFind = null
        held.clear(); usernameLookups.clear(); deleteDown = false; onDelete = null
        updates.clear(); updateScript.clear(); verifications.clear(); currentPassword = null; onUpdate = null
        banned.clear(); banResult = BanResult.Banned; banDown = false
    }
}

/** account-provisioning: Atomic provisioning, Username uniqueness, Generated password; design D8. */
@Import(TestcontainersConfiguration::class, ProvisionUserUseCaseTest.Fakes::class)
@SpringBootTest
class ProvisionUserUseCaseTest @Autowired constructor(
    private val useCase: ProvisionUserUseCase,
    private val clerk: FakeIdentityProvider,
    private val events: ProvisionUserUseCaseTest.Events,
    private val commitBomb: ProvisionUserUseCaseTest.CommitBomb,
    private val jdbc: JdbcTemplate,
    private val tx: TransactionTemplate,
) {
    @TestConfiguration(proxyBeanMethods = false)
    class Fakes {
        @Bean
        @Primary
        fun fakeIdentityProvider() = FakeIdentityProvider()

        /** Generous limits: the suites share one context, and the real ones (100 an hour) would cut them off. The limits are tested on their own. */
        @Bean
        @Primary
        fun registrationLimiter() = RegistrationLimiter(1_000_000, 1_000, 1_000, java.time.Duration.ofHours(1), com.github.benmanes.caffeine.cache.Ticker.systemTicker())

        @Bean
        fun events() = Events()

        @Bean
        fun commitBomb() = CommitBomb()
    }

    /**
     * When armed, makes the transaction that publishes [UserChanged] fail in `afterCommit`: the data is
     * committed and the caller of commit still gets an exception (a transactional event listener would
     * have its exception swallowed, so a raw synchronization is used).
     */
    class CommitBomb {
        @Volatile var armed = false

        @EventListener
        fun on(event: UserChanged) {
            if (!armed) return
            armed = false
            TransactionSynchronizationManager.registerSynchronization(
                object : TransactionSynchronization {
                    override fun afterCommit() = throw IllegalStateException("failure after commit")
                },
            )
        }
    }

    class Events {
        val users = CopyOnWriteArrayList<UserId>()

        @EventListener
        fun on(event: UserChanged) {
            users += event.userId
        }
    }

    private val system = TenantContext(gymId = null, userId = null, role = Role.SYSTEM)

    @AfterTest
    fun reset() {
        clerk.reset()
        events.users.clear()
        commitBomb.armed = false
    }

    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(system) { tx.execute { block() } }

    private fun uniqueName(prefix: String) = prefix + UUID.randomUUID().toString().replace("-", "").take(8)

    private fun seedGym(code: String = uniqueName("g")): Pair<GymId, String> = GymId(
        checkNotNull(
            asSystem {
                jdbc.queryForObject(
                    "insert into gym (code, name, language, timezone, valid_until) " +
                        "values (?, ?, 'pt-BR', 'America/Sao_Paulo', current_date + 30) returning id",
                    UUID::class.java, code, code,
                )
            },
        ),
    ) to code

    private fun provision(
        gym: GymId,
        username: String = "ana",
        key: String = UUID.randomUUID().toString(),
        role: Role = Role.MEMBER,
    ): ProvisionResult = TenantContextHolder.with(TenantContext(gym, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
        useCase.provision(
            ProvisionUserCommand(
                gymId = gym,
                role = role,
                username = username,
                displayName = "Ana Silva",
                membershipValidUntil = LocalDate.now().plusDays(30).takeIf { role == Role.MEMBER },
                idempotencyKey = key,
            ),
        )
    }

    private fun rows(gym: GymId): List<Map<String, Any?>> = checkNotNull(
        asSystem { jdbc.queryForList("select * from app_user where gym_id = ?", gym.value) },
    )

    private fun count(sql: String, vararg args: Any): Int = checkNotNull(asSystem { jdbc.queryForObject(sql, Int::class.java, *args) })

    @Test
    fun `an admin creates a member in Clerk and locally with a one-time password`() {
        val (gym, code) = seedGym()

        val result = assertIs<ProvisionResult.Created>(provision(gym))

        val (clerkUsername, clerkPassword, externalId) = clerk.created.single()
        assertEquals("${code}_ana", clerkUsername)
        assertEquals(result.initialPassword, clerkPassword)
        assertEquals(16, checkNotNull(result.initialPassword).length)
        assertEquals(result.user.id, externalId)
        assertEquals(UserStatus.ACTIVE, result.user.status)
        assertTrue(result.user.mustChangePassword)
        val row = rows(gym).single()
        assertEquals("ACTIVE", row["status"])
        assertEquals(clerk.existing[externalId], row["clerk_user_id"])
        assertEquals(true, row["must_change_password"])
        assertEquals(1, count("select count(*) from member_profile where user_id = ?", result.user.id.value))
        assertFalse(row.values.any { it.toString().contains(result.initialPassword) }, "the password must not be stored")
        assertTrue(result.user.id in events.users, "UserChanged must be published when the user becomes ACTIVE")
    }

    @Test
    fun `a trainer needs no member profile`() {
        val (gym, _) = seedGym()

        val result = assertIs<ProvisionResult.Created>(provision(gym, role = Role.TRAINER))

        assertEquals(Role.TRAINER, result.user.role)
        assertEquals(0, count("select count(*) from member_profile where user_id = ?", result.user.id.value))
    }

    @Test
    fun `a breached password is regenerated and the account is created with the new one`() {
        val (gym, _) = seedGym()
        clerk.script += { CreateUserResult.PasswordRejected }

        val result = assertIs<ProvisionResult.Created>(provision(gym))

        assertEquals(2, clerk.created.size)
        assertNotEquals(clerk.created[0].second, clerk.created[1].second)
        assertEquals(clerk.created[1].second, result.initialPassword)
        assertEquals(UserStatus.ACTIVE, result.user.status)
    }

    @Test
    fun `when every attempt is rejected no local user and no Clerk user remain`() {
        val (gym, _) = seedGym()
        repeat(3) { clerk.script += { CreateUserResult.PasswordRejected } }

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym) }

        assertEquals(3, clerk.created.size)
        assertTrue(rows(gym).isEmpty())
        assertTrue(clerk.existing.isEmpty())
    }

    @Test
    fun `a Clerk outage leaves a FAILED user that the same idempotency key resumes`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }

        assertEquals("FAILED", rows(gym).single()["status"])
        clerk.down = false

        val retried = assertIs<ProvisionResult.Created>(provision(gym, key = key))

        assertEquals(1, rows(gym).size)
        assertEquals(UserStatus.ACTIVE, retried.user.status)
        assertEquals(16, checkNotNull(retried.initialPassword).length)
    }

    /** Leaves the user PENDING as a crash between the steps would, last touched [minutesAgo] minutes ago. */
    private fun strandAsPending(gym: GymId, minutesAgo: Long) {
        asSystem {
            jdbc.update(
                "update app_user set status = 'PENDING', updated_at = now() - make_interval(mins => ?) where gym_id = ?",
                minutesAgo.toInt(), gym.value,
            )
        }
    }

    @Test
    fun `a PENDING user stranded past the timeout is resumed by the same idempotency key`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }
        clerk.down = false
        strandAsPending(gym, minutesAgo = 10)

        val retried = assertIs<ProvisionResult.Created>(provision(gym, key = key))

        assertEquals(UserStatus.ACTIVE, retried.user.status)
        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `a recently touched PENDING user is in progress elsewhere so the retry replays it without calling Clerk`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }
        clerk.down = false
        clerk.created.clear()
        strandAsPending(gym, minutesAgo = 0)

        val replay = assertIs<ProvisionResult.Replayed>(provision(gym, key = key))

        assertEquals(UserStatus.PENDING, replay.user.status)
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `losing the link to another request deletes only our own Clerk user and replays the winner`() {
        val (gym, _) = seedGym()
        // While we are inside Clerk, another request links the user to its own Clerk user.
        clerk.onCreate = {
            asSystem {
                jdbc.update(
                    "update app_user set status = 'ACTIVE', clerk_user_id = 'user_winner' where gym_id = ?",
                    gym.value,
                )
            }
        }

        val result = assertIs<ProvisionResult.Replayed>(provision(gym))

        assertEquals("user_winner", result.user.clerkUserId)
        assertEquals(1, clerk.deleted.size, "exactly our own Clerk user is compensated")
        assertNotEquals("user_winner", clerk.deleted.single())
        assertEquals("user_winner", rows(gym).single()["clerk_user_id"])
        assertEquals("ACTIVE", rows(gym).single()["status"])
    }

    /**
     * Another request takes the user over while ours is inside Clerk: the row is touched and its version
     * moves on, but the user stays PENDING with no Clerk id, exactly as a takeover that is still in flight.
     */
    private fun takeOverOnFirstClerkCall(gym: GymId) {
        var taken = false
        clerk.onCreate = {
            if (!taken) {
                taken = true
                asSystem { jdbc.update("update app_user set version = version + 1, updated_at = now() where gym_id = ?", gym.value) }
            }
        }
    }

    @Test
    fun `a request that lost its user to a takeover cannot activate it and deletes only its own Clerk user`() {
        val (gym, _) = seedGym()
        takeOverOnFirstClerkCall(gym)

        val result = assertIs<ProvisionResult.Replayed>(provision(gym))

        assertEquals(UserStatus.PENDING, result.user.status)
        assertEquals(1, clerk.deleted.size, "our own Clerk user is compensated")
        val row = rows(gym).single()
        assertEquals("PENDING", row["status"])
        assertNull(row["clerk_user_id"], "the takeover, not the stale request, links the user")
    }

    @Test
    fun `a request that lost its user to a takeover cannot mark it FAILED`() {
        val (gym, _) = seedGym()
        takeOverOnFirstClerkCall(gym)
        clerk.down = true

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym) }

        assertEquals("PENDING", rows(gym).single()["status"], "the takeover's PENDING user must not be failed by the stale request")
    }

    @Test
    fun `a request that lost its user to a takeover cannot delete it after exhausting its attempts`() {
        val (gym, _) = seedGym()
        takeOverOnFirstClerkCall(gym)
        repeat(3) { clerk.script += { CreateUserResult.PasswordRejected } }

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym) }

        assertEquals(1, rows(gym).size, "the takeover's user must survive the stale request's compensation")
    }

    @Test
    fun `a request that lost its user to a takeover does not delete the Clerk user it finds by external id`() {
        val (gym, _) = seedGym()
        takeOverOnFirstClerkCall(gym)
        clerk.script += {
            // The takeover created the Clerk user a moment ago; our own create then reports the username as taken.
            clerk.existing[clerk.created.last().third] = "user_takeover"
            CreateUserResult.UsernameTaken
        }

        val result = assertIs<ProvisionResult.Replayed>(provision(gym))

        assertEquals(UserStatus.PENDING, result.user.status)
        assertTrue(clerk.deleted.isEmpty(), "the takeover's live Clerk user must not be deleted")
    }

    @Test
    fun `every status change moves updated_at forward`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }
        asSystem { jdbc.update("update app_user set updated_at = now() - interval '1 hour' where gym_id = ?", gym.value) }
        clerk.down = false

        provision(gym, key = key)

        val recent = count("select count(*) from app_user where gym_id = ? and updated_at > now() - interval '1 minute'", gym.value)
        assertEquals(1, recent, "the resume and the activation must both touch updated_at")
    }

    @Test
    fun `a username Clerk already holds for someone else is a conflict and leaves nothing behind`() {
        val (gym, _) = seedGym()
        clerk.script += { CreateUserResult.UsernameTaken }

        assertFailsWith<ProvisioningException.UsernameTaken> { provision(gym) }

        assertTrue(rows(gym).isEmpty())
    }

    @Test
    fun `a username Clerk refuses is reported as such, is not retried and leaves nothing behind`() {
        val (gym, _) = seedGym()
        clerk.script += { CreateUserResult.UsernameRejected }

        assertFailsWith<ProvisioningException.UsernameRejected> { provision(gym) }

        assertEquals(1, clerk.created.size)
        assertTrue(rows(gym).isEmpty())
    }

    @Test
    fun `a Clerk misconfiguration is a 503 for the caller but is logged by name`() {
        val (gym, _) = seedGym()
        val logger = org.slf4j.LoggerFactory.getLogger(ProvisionUserUseCase::class.java) as ch.qos.logback.classic.Logger
        val appender = ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            clerk.script += { throw IdentityProviderMisconfiguredException("Clerk instance requires fields the platform does not send: email_address. Configure Clerk: username sign-in on, email/phone not required") }

            assertFailsWith<ProvisioningException.Unavailable> { provision(gym) }

            val errors = appender.list.filter { it.level == ch.qos.logback.classic.Level.ERROR }.map { it.formattedMessage }
            assertTrue(errors.any { it.contains("email_address") && it.contains("Configure Clerk") }, errors.toString())
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `an earlier Clerk user of ours is replaced so the caller gets a password that works`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }
        val externalId = clerk.created.single().third
        // The first request did reach Clerk, which created the user, but its answer was lost.
        clerk.existing[externalId] = "user_orphan"
        clerk.down = false
        clerk.script += { CreateUserResult.UsernameTaken }

        val result = assertIs<ProvisionResult.Created>(provision(gym, key = key))

        assertEquals(listOf("user_orphan"), clerk.deleted)
        assertEquals(UserStatus.ACTIVE, result.user.status)
        assertNotEquals("user_orphan", clerk.existing[externalId])
    }

    @Test
    fun `a local failure after Clerk created the user deletes the Clerk user`() {
        val (gym, _) = seedGym()
        val (otherGym, _) = seedGym()
        provision(otherGym, "bia")
        val takenClerkId = checkNotNull(rows(otherGym).single()["clerk_user_id"]).toString()
        // Clerk answers with an id another local user already owns, so linking the new user fails.
        clerk.script += { CreateUserResult.Created(takenClerkId) }

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym) }

        assertEquals(listOf(takenClerkId), clerk.deleted)
        assertEquals("FAILED", rows(gym).single()["status"])
        assertEquals("ACTIVE", rows(otherGym).single()["status"])
    }

    @Test
    fun `an exception at commit time after the user became ACTIVE keeps the Clerk user and succeeds`() {
        val (gym, _) = seedGym()
        // The transaction commits, then an after-commit listener throws: the caller of commit sees an exception.
        commitBomb.armed = true

        val result = assertIs<ProvisionResult.Created>(provision(gym))

        assertFalse(commitBomb.armed, "the after-commit failure must actually have happened")
        assertTrue(clerk.deleted.isEmpty(), "the Clerk user belongs to an ACTIVE local user and must stay")
        val row = rows(gym).single()
        assertEquals("ACTIVE", row["status"])
        assertEquals(clerk.existing[result.user.id], row["clerk_user_id"])
        assertEquals(clerk.created.single().second, result.initialPassword)
    }

    @Test
    fun `an unexpected exception from the Clerk step marks the user FAILED instead of leaving it PENDING`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.onCreate = { throw IllegalStateException("unexpected client bug") }

        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, key = key) }

        assertEquals("FAILED", rows(gym).single()["status"])
        clerk.onCreate = null

        assertIs<ProvisionResult.Created>(provision(gym, key = key))
    }

    @Test
    fun `usernames are unique per gym ignoring case and reusable across gyms`() {
        val (gym, _) = seedGym()
        val (otherGym, _) = seedGym()
        provision(gym, "ana")

        assertFailsWith<ProvisioningException.UsernameTaken> { provision(gym, "Ana") }
        assertEquals(1, clerk.created.size, "a local conflict must not reach Clerk")

        assertIs<ProvisionResult.Created>(provision(otherGym, "ana"))
        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `the same idempotency key and request returns the existing user without a second Clerk call or password`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        val first = assertIs<ProvisionResult.Created>(provision(gym, key = key))

        val second = assertIs<ProvisionResult.Replayed>(provision(gym, key = key))

        assertEquals(first.user.id, second.user.id)
        assertEquals(1, clerk.created.size)
        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `an idempotency key must be 1 to 255 printable ASCII characters without whitespace or control characters`() {
        val (gym, _) = seedGym()
        listOf("", "x".repeat(256), "has space", "tab\there", "line\nbreak", "nul\u0000", "cl\u00e9", "\u007f").forEach { key ->
            assertFailsWith<ProvisioningException.Invalid>("key <$key>") { provision(gym, key = key) }
        }
        assertTrue(clerk.created.isEmpty())

        assertIs<ProvisionResult.Created>(provision(gym, "ana", "x".repeat(255)))
        assertIs<ProvisionResult.Created>(provision(gym, "bia", "!~09az-AZ_.:/+="))
    }

    @Test
    fun `claiming a key purges keys older than the retention of settled users but keeps those of unfinished ones`() {
        val (gym, _) = seedGym()
        val settledKey = UUID.randomUUID().toString()
        val unfinishedKey = UUID.randomUUID().toString()
        provision(gym, "ana", settledKey)
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { provision(gym, "bia", unfinishedKey) }
        clerk.down = false
        asSystem { jdbc.update("update idempotency_key set created_at = now() - interval '25 hours' where gym_id = ?", gym.value) }
        val recentKey = UUID.randomUUID().toString()

        provision(gym, "caio", recentKey)

        val keys = checkNotNull(asSystem { jdbc.queryForList("select key from idempotency_key where gym_id = ?", String::class.java, gym.value) })
        assertEquals(setOf(unfinishedKey, recentKey), keys.toSet(), "an expired key of an ACTIVE user is purged; a FAILED user's key still resumes it")
    }

    @Test
    fun `the same idempotency key with a different request is refused and keys are scoped per gym`() {
        val (gym, _) = seedGym()
        val (otherGym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        provision(gym, "ana", key)

        assertFailsWith<ProvisioningException.IdempotencyKeyReused> { provision(gym, "bia", key) }
        assertEquals(1, rows(gym).size)

        assertIs<ProvisionResult.Created>(provision(otherGym, "ana", key))
    }

    @Test
    fun `an unknown gym is refused before anything is written`() {
        val ghost = GymId(UUID.randomUUID())

        assertFailsWith<ProvisioningException.GymNotFound> { provision(ghost) }

        assertNull(clerk.created.firstOrNull())
    }

    @Test
    fun `a command for another gym than the bound tenant is refused before anything is written`() {
        val (tenantGym, _) = seedGym()
        val (otherGym, _) = seedGym()
        val command = ProvisionUserCommand(otherGym, Role.TRAINER, "ana", "Ana", null, UUID.randomUUID().toString())

        TenantContextHolder.with(TenantContext(tenantGym, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
            assertFailsWith<ProvisioningException.GymMismatch> { useCase.provision(command) }
        }
        TenantContextHolder.with(TenantContext(null, UserId(UUID.randomUUID()), Role.SUPERADMIN)) {
            assertFailsWith<ProvisioningException.GymMismatch> { useCase.provision(command) }
        }

        assertTrue(clerk.created.isEmpty())
        assertTrue(rows(otherGym).isEmpty())
    }

    @Test
    fun `the request fingerprint cannot collide when a field contains the separator`() {
        val gym = GymId(UUID.randomUUID())
        val a = ProvisionUserCommand(gym, Role.TRAINER, "a|b", "c", null, "k")
        val b = ProvisionUserCommand(gym, Role.TRAINER, "a", "b|c", null, "k")

        assertNotEquals(requestFingerprint(a), requestFingerprint(b))
        assertEquals(requestFingerprint(a), requestFingerprint(a.copy(idempotencyKey = "another")), "the key is not part of the request")
    }

    @Test
    fun `the username format duplicated here is the one tenancy enforces`() {
        val field = Class.forName("com.stratai.gym.saas.tenancy.domain.Username").getDeclaredField("FORMAT")
        field.isAccessible = true

        assertEquals((field.get(null) as Regex).pattern, USERNAME_FORMAT.pattern)
    }

    @Test
    fun `a member needs a membership end date and platform roles cannot be provisioned`() {
        val (gym, _) = seedGym()
        val member = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana", null, "k")

        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(role = Role.SUPERADMIN)) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(role = Role.SYSTEM)) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(username = "a b", membershipValidUntil = LocalDate.now())) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(username = "ana.silva", membershipValidUntil = LocalDate.now())) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(username = "-ana", membershipValidUntil = LocalDate.now())) }
        assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(displayName = "  ", membershipValidUntil = LocalDate.now())) }
    }

    // --- Self-registration variant (member-self-registration, design D2, D4, D7) ---

    private fun register(
        gym: GymId,
        username: String = "ana",
        key: String = UUID.randomUUID().toString(),
        password: String = "my-own-passphrase",
    ): ProvisionResult = TenantContextHolder.with(TenantContext(gym, null, Role.SYSTEM)) {
        useCase.register(
            ProvisionUserCommand(
                gymId = gym,
                role = Role.MEMBER,
                username = username,
                displayName = "Ana Silva",
                membershipValidUntil = LocalDate.now(),
                idempotencyKey = key,
                origin = UserOrigin.SELF,
                passwordSource = PasswordSource.Supplied(password),
            ),
        )
    }

    @Test
    fun `a self-registration uses the member's password, is awaiting approval and returns no password`() {
        val (gym, code) = seedGym()

        val result = assertIs<ProvisionResult.Created>(register(gym, password = "my-own-passphrase"))

        assertNull(result.initialPassword)
        assertEquals(UserStatus.AWAITING_APPROVAL, result.user.status)
        assertFalse(result.user.mustChangePassword)
        assertEquals(UserOrigin.SELF, result.user.origin)
        val (clerkUsername, clerkPassword, _) = clerk.created.single()
        assertEquals("${code}_ana", clerkUsername)
        assertEquals("my-own-passphrase", clerkPassword)
        val row = rows(gym).single()
        assertEquals("AWAITING_APPROVAL", row["status"])
        assertEquals(false, row["must_change_password"])
        assertEquals("SELF", row["origin"])
        assertNull(row["approved_at"])
        assertFalse(row.values.any { it.toString().contains("my-own-passphrase") }, "the password must not be stored")
        assertTrue(result.user.id in events.users)
    }

    @Test
    fun `a password the member chose is tried once and a rejection leaves nothing behind`() {
        val (gym, _) = seedGym()
        clerk.script += { CreateUserResult.PasswordRejected }

        assertFailsWith<ProvisioningException.PasswordRejected> { register(gym) }

        assertEquals(1, clerk.created.size, "a supplied password is never regenerated or retried")
        assertTrue(rows(gym).isEmpty())
        assertTrue(clerk.existing.isEmpty())
    }

    @Test
    fun `a Clerk outage leaves a FAILED self-registration that the same key resumes with the current password`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        clerk.down = true
        assertFailsWith<ProvisioningException.Unavailable> { register(gym, key = key, password = "first-passphrase") }
        assertEquals("FAILED", rows(gym).single()["status"])
        clerk.down = false

        val retried = assertIs<ProvisionResult.Created>(register(gym, key = key, password = "second-passphrase"))

        assertEquals("second-passphrase", clerk.created.last().second)
        assertEquals(UserStatus.AWAITING_APPROVAL, retried.user.status)
        assertEquals(1, rows(gym).size)
    }

    @Test
    fun `an exception at commit time after a self-registration settled keeps it linked and awaiting approval`() {
        val (gym, _) = seedGym()
        // The transaction commits, then an after-commit listener throws: the response of the link is lost.
        commitBomb.armed = true

        val result = assertIs<ProvisionResult.Created>(register(gym))

        assertFalse(commitBomb.armed, "the after-commit failure must actually have happened")
        assertTrue(clerk.deleted.isEmpty(), "the Clerk user belongs to a settled local user and must stay")
        assertEquals(UserStatus.AWAITING_APPROVAL, result.user.status)
        assertNull(result.initialPassword)
        val row = rows(gym).single()
        assertEquals("AWAITING_APPROVAL", row["status"])
        assertEquals(clerk.existing[result.user.id], row["clerk_user_id"])
    }

    @Test
    fun `an awaiting approval registration is never taken over by a retry even when it is old`() {
        val (gym, _) = seedGym()
        val key = UUID.randomUUID().toString()
        register(gym, key = key)
        clerk.created.clear()
        asSystem { jdbc.update("update app_user set updated_at = now() - make_interval(mins => 600) where gym_id = ?", gym.value) }

        val replay = assertIs<ProvisionResult.Replayed>(register(gym, key = key))

        assertEquals(UserStatus.AWAITING_APPROVAL, replay.user.status)
        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `the admin path refuses a self-registration or a supplied password and its keys cannot use the registration namespace`() {
        val (gym, _) = seedGym()
        val member = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana", LocalDate.now(), "k")

        TenantContextHolder.with(TenantContext(gym, UserId(UUID.randomUUID()), Role.GYM_ADMIN)) {
            assertFailsWith<ProvisioningException.NotAllowed> { useCase.provision(member.copy(origin = UserOrigin.SELF)) }
            assertFailsWith<ProvisioningException.NotAllowed> { useCase.provision(member.copy(passwordSource = PasswordSource.Supplied("a-passphrase"))) }
            assertFailsWith<ProvisioningException.Invalid> { useCase.provision(member.copy(idempotencyKey = "registration:k")) }
        }

        assertTrue(clerk.created.isEmpty())
        assertTrue(rows(gym).isEmpty())
    }

    @Test
    fun `registering is limited to a member with a supplied password`() {
        val (gym, _) = seedGym()
        val self = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana", LocalDate.now(), "k", UserOrigin.SELF, PasswordSource.Supplied("a-passphrase"))

        TenantContextHolder.with(TenantContext(gym, null, Role.SYSTEM)) {
            assertFailsWith<ProvisioningException.NotAllowed> { useCase.register(self.copy(role = Role.TRAINER)) }
            assertFailsWith<ProvisioningException.NotAllowed> { useCase.register(self.copy(passwordSource = PasswordSource.Generated)) }
            assertFailsWith<ProvisioningException.NotAllowed> { useCase.register(self.copy(origin = UserOrigin.ADMIN)) }
        }

        assertTrue(clerk.created.isEmpty())
    }

    @Test
    fun `a self-registration fingerprint leaves out the password and the placeholder date and an admin one keeps its fields`() {
        val gym = GymId(UUID.randomUUID())
        val self = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana", LocalDate.of(2026, 1, 1), "k", UserOrigin.SELF, PasswordSource.Supplied("one-passphrase"))

        assertEquals(
            requestFingerprint(self),
            requestFingerprint(self.copy(membershipValidUntil = LocalDate.of(2026, 1, 2), passwordSource = PasswordSource.Supplied("another-passphrase"))),
        )
        assertNotEquals(requestFingerprint(self), requestFingerprint(self.copy(username = "bia")))
        val admin = self.copy(origin = UserOrigin.ADMIN, passwordSource = PasswordSource.Generated)
        assertNotEquals(requestFingerprint(admin), requestFingerprint(admin.copy(membershipValidUntil = LocalDate.of(2026, 1, 2))))
        assertNotEquals(requestFingerprint(admin), requestFingerprint(self))
        assertFalse(PasswordSource.Supplied("one-passphrase").toString().contains("one-passphrase"))
    }

    @Test
    fun `registering under another gym's tenant context is refused before anything is written`() {
        val (gym, _) = seedGym()
        val (otherGym, _) = seedGym()
        val self = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana", LocalDate.now(), "k", UserOrigin.SELF, PasswordSource.Supplied("a-passphrase"))

        TenantContextHolder.with(TenantContext(otherGym, null, Role.SYSTEM)) {
            assertFailsWith<ProvisioningException.GymMismatch> { useCase.register(self) }
        }

        assertTrue(clerk.created.isEmpty())
        assertTrue(rows(gym).isEmpty())
        assertTrue(rows(otherGym).isEmpty())
    }

    @Test
    fun `the ADMIN fingerprint stays the formula keys stored before self-registration were hashed with`() {
        val gym = GymId(UUID.randomUUID())
        val command = ProvisionUserCommand(gym, Role.MEMBER, "ana", "Ana Silva", LocalDate.of(2026, 3, 1), "k")
        val canonical = listOf<Any?>(Role.MEMBER, "ana", "Ana Silva", LocalDate.of(2026, 3, 1))
            .joinToString("") { field -> field?.toString()?.let { "${it.length}:$it" } ?: "-" }
        val legacy = java.security.MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).joinToString("") { "%02x".format(it) }

        assertEquals(legacy, requestFingerprint(command))
        assertEquals("6:MEMBER3:ana9:Ana Silva10:2026-03-01", canonical)
    }
}
