package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.PasswordGenerator
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/** Where the account's first password comes from. */
sealed interface PasswordSource {
    /** The platform generates a password and shows it to the caller once; a rejected one is regenerated. */
    data object Generated : PasswordSource

    /** The member chose the password: it is tried once, and a rejection goes back to the member instead of being replaced. */
    data class Supplied(val value: String) : PasswordSource {
        /** A data class would print the password; nothing that logs a command may ever see it. */
        override fun toString() = "Supplied(redacted)"
    }

    /**
     * No password was sent. That is enough to replay a registration that already settled (the caller lost the response);
     * a request that would have to create the account is refused as an unavailable registration (the same answer as an unknown gym), and one that would resume it as invalid, before either changes anything.
     */
    data object Absent : PasswordSource
}

/** Everything needed to create one account; who may ask for it is decided by the caller (adapter). */
data class ProvisionUserCommand(
    val gymId: GymId,
    val role: Role,
    val username: String,
    val displayName: String,
    /** Required for a MEMBER, ignored for other roles. */
    val membershipValidUntil: LocalDate?,
    val idempotencyKey: String,
    /** A SELF account is settled to AWAITING_APPROVAL, never ACTIVE (see [AppUserRepository.activate]). */
    val origin: UserOrigin = UserOrigin.ADMIN,
    val passwordSource: PasswordSource = PasswordSource.Generated,
)

sealed interface ProvisionResult {
    /**
     * The account was created; [initialPassword] is shown to the caller this once and never stored. It is null when the
     * member chose their own password, which this platform never sees again.
     */
    data class Created(val user: AppUser, val initialPassword: String?) : ProvisionResult {
        /** A data class would print the password; nothing that logs a result may ever see it. */
        override fun toString() = "Created(user=${user.id})"
    }

    /** The idempotency key was already used by an equal request; the password is not shown again. */
    data class Replayed(val user: AppUser) : ProvisionResult
}

/** Why provisioning failed; each case maps to its own API error in the adapter. */
sealed class ProvisioningException(message: String) : RuntimeException(message) {
    /** The username is taken in the gym (locally or in Clerk). Nothing is left behind. */
    class UsernameTaken : ProvisioningException("Username is already taken")

    /** The identity provider refuses the username although it passed our format. The local row is removed on a best-effort basis; a leftover is collected by the reconciler. */
    class UsernameRejected : ProvisioningException("The identity provider does not accept this username")

    /** The identity provider refuses the password the member chose; nothing is left behind and no other password is tried. */
    class PasswordRejected : ProvisioningException("The identity provider does not accept this password")

    /** The command is malformed; nothing was written. The message is safe to show the caller. */
    class Invalid(message: String) : ProvisioningException(message)

    /** The idempotency key was already used for a different request. */
    class IdempotencyKeyReused : ProvisioningException("Idempotency key was used for a different request")

    class GymNotFound : ProvisioningException("Gym not found")

    /** The gym already has 50 open self-registrations; nothing was written. A soft cap: concurrent requests can overshoot it slightly. */
    class QueueFull : ProvisioningException("The gym has too many registrations awaiting approval")

    /** The caller may not create this kind of account. */
    class NotAllowed : ProvisioningException("Not allowed to create this account")

    /** The command targets a gym other than the tenant the request runs for; nothing was written. */
    class GymMismatch : ProvisioningException("The gym does not match the request's tenant")

    /** Clerk or the local write failed; the request may be retried (same idempotency key to resume). */
    class Unavailable(message: String) : ProvisioningException(message)
}

/**
 * Mirrors `tenancy.domain.Username` (design D11), which this module cannot import until tenancy exposes it.
 * A test compares the two patterns, so a change on one side fails the build until the other follows.
 */
internal val USERNAME_FORMAT = Regex("^[a-z0-9][a-z0-9-]{1,28}[a-z0-9]$")

/**
 * SHA-256 of what identifies a request apart from its key. Fields are length-prefixed, not joined with a
 * separator, so a value containing the separator cannot shift into the next field and collide.
 */
internal fun requestFingerprint(command: ProvisionUserCommand): String {
    // The password is never part of it. A SELF request leaves the membership date out too: it is a placeholder that
    // changes every day, so a later retry of the same request must not be refused as a different one. An ADMIN
    // request keeps the exact fields it always had, so keys stored before self-registration still replay.
    val fields = when (command.origin) {
        UserOrigin.ADMIN -> listOf(command.role, command.username, command.displayName, command.membershipValidUntil)
        UserOrigin.SELF -> listOf(command.role, command.origin, command.username, command.displayName)
    }
    val canonical = fields.joinToString("") { field -> field?.toString()?.let { "${it.length}:$it" } ?: "-" }
    return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).joinToString("") { "%02x".format(it) }
}

/**
 * Creates a user local-first (design D8): insert the user as PENDING, create the Clerk user tagged
 * with the local id as `external_id`, then mark the user ACTIVE with `must_change_password`.
 *
 * Each step is its own short transaction and the Clerk call runs outside any, so no database
 * connection is held while waiting for Clerk. That is why the class opts out of an ambient
 * transaction (`NOT_SUPPORTED`) instead of being one big `@Transactional` method: a rollback could
 * not undo a Clerk user anyway. Consistency comes from compensation instead:
 *
 * - Clerk refuses a generated password: regenerate, up to [MAX_ATTEMPTS] attempts, then remove the local user. A password the
 *   member supplied is tried once: a refusal removes the local user and goes back to the member as [ProvisioningException.PasswordRejected].
 * - A self-registered user is settled to AWAITING_APPROVAL, never ACTIVE, by the same statement the reconciler uses.
 * - Clerk holds the username: if the user is ours (an earlier answer was lost) it is replaced so the
 *   caller gets a password that works; otherwise the local user is removed and the request conflicts.
 * - Clerk is unavailable: the user stays FAILED for the reconciler; the same idempotency key resumes it.
 * - Linking the local user fails after Clerk created the user: the Clerk user is deleted, the user FAILED,
 *   unless a read-back shows the link did commit (then it is a success).
 * - Any other unexpected failure in the Clerk step marks the user FAILED too; a PENDING user nobody touched
 *   for [pendingTimeout] is resumable as well.
 * - Resuming locks the user row and flips it with a conditional update, so concurrent retries of one key
 *   produce one winner and replays.
 *
 * Runs in the request's tenant context (bound before the first step); passwords are never logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class ProvisionUserUseCase(
    private val users: AppUserRepository,
    private val keys: IdempotencyKeys,
    private val gyms: GymBrandingReader,
    private val identity: IdentityProvider,
    private val passwords: PasswordGenerator,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
    /** A PENDING user untouched for this long was abandoned (crash, lost failure mark) and may be resumed. */
    @Value("\${identity.provisioning.pending-timeout:PT2M}") private val pendingTimeout: Duration,
) {
    /**
     * The SUPERADMIN creates the GYM_ADMIN of [gymId] (account-provisioning: Who creates whom). The superadmin has no
     * tenant, so the whole run is bound to the target gym, still as SUPERADMIN: the writes pass row level security as
     * a privileged role and the gym check of [provision] holds. The caller's role is decided before anything is looked up.
     *
     * Keys are scoped per gym, and the gym's own admin keys live in the same scope, so the superadmin's keys are stored
     * under [PLATFORM_KEY_PREFIX]: the same client key can never collide with, or replay, one of the gym admin's. The
     * client key is validated first, against the room the prefix leaves in the 255 characters of the column.
     */
    fun provisionGymAdmin(gymId: GymId, username: String, displayName: String, idempotencyKey: String): ProvisionResult {
        val caller = TenantContextHolder.require()
        if (!AccessPolicy.canCreateGymAdmin(AccessPrincipal(caller.userId ?: throw ProvisioningException.NotAllowed(), caller.gymId, caller.role))) {
            throw ProvisioningException.NotAllowed()
        }
        requireValidKey(idempotencyKey, MAX_KEY_LENGTH - PLATFORM_KEY_PREFIX.length)
        val command = ProvisionUserCommand(gymId, Role.GYM_ADMIN, username, displayName.trim(), null, PLATFORM_KEY_PREFIX + idempotencyKey)
        return TenantContextHolder.with(caller.copy(gymId = gymId)) { provisionValidated(command) }
    }

    /**
     * The gym admin's own path (TRAINER and MEMBER accounts). Its keys may never start with [PLATFORM_KEY_PREFIX]:
     * that namespace belongs to the superadmin's keys of the same gym, so a client key there could replay or collide with one.
     */
    fun provision(command: ProvisionUserCommand): ProvisionResult {
        if (command.idempotencyKey.startsWith(PLATFORM_KEY_PREFIX)) {
            throw ProvisioningException.Invalid("The idempotency key must not start with \"$PLATFORM_KEY_PREFIX\"")
        }
        if (command.idempotencyKey.startsWith(REGISTRATION_KEY_PREFIX)) {
            throw ProvisioningException.Invalid("The idempotency key must not start with \"$REGISTRATION_KEY_PREFIX\"")
        }
        if (command.origin != UserOrigin.ADMIN || command.passwordSource != PasswordSource.Generated) throw ProvisioningException.NotAllowed()
        return provisionValidated(command)
    }

    /**
     * The public self-registration path: a MEMBER account with the member's own password, settled to AWAITING_APPROVAL
     * instead of ACTIVE. The caller (RegisterMemberUseCase) has already decided the gym accepts registrations and bound
     * the request to it. Keys live in their own namespace, [REGISTRATION_KEY_PREFIX], like the superadmin's, so a client
     * key can never replay or collide with an admin's.
     */
    fun register(command: ProvisionUserCommand): ProvisionResult {
        if (command.origin != UserOrigin.SELF || command.passwordSource == PasswordSource.Generated || command.role != Role.MEMBER) {
            throw ProvisioningException.NotAllowed()
        }
        requireValidKey(command.idempotencyKey, MAX_KEY_LENGTH - REGISTRATION_KEY_PREFIX.length)
        return provisionValidated(command.copy(idempotencyKey = REGISTRATION_KEY_PREFIX + command.idempotencyKey))
    }

    private fun provisionValidated(command: ProvisionUserCommand): ProvisionResult {
        val username = command.username.trim().lowercase()
        if (command.role !in PROVISIONABLE_ROLES) throw ProvisioningException.Invalid("Role ${command.role} cannot be provisioned")
        if (!USERNAME_FORMAT.matches(username)) throw ProvisioningException.Invalid("Username must be 3-30 lowercase letters, digits or hyphens, not starting or ending with a hyphen")
        if (command.displayName.isBlank()) throw ProvisioningException.Invalid("A display name is required")
        if (command.role == Role.MEMBER && command.membershipValidUntil == null) {
            throw ProvisioningException.Invalid("A member needs a membership end date")
        }
        if (command.origin == UserOrigin.SELF && command.role != Role.MEMBER) throw ProvisioningException.Invalid("Only a member can self-register")
        requireValidKey(command.idempotencyKey, MAX_KEY_LENGTH)
        // Row level security would turn a foreign gym into an opaque database error; refuse it explicitly.
        if (TenantContextHolder.get()?.gymId != command.gymId) throw ProvisioningException.GymMismatch()
        val start = checkNotNull(tx.execute { begin(command.copy(username = username)) })
        return when (start) {
            is Start.Existing -> ProvisionResult.Replayed(start.user)
            is Start.Register -> registerWithClerk(start.user, start.gymCode, command.passwordSource)
        }
    }

    private fun requireValidKey(key: String, maxLength: Int) {
        if (key.length !in 1..maxLength || !key.all { it in PRINTABLE_ASCII }) {
            throw ProvisioningException.Invalid("The idempotency key must have 1 to $maxLength printable ASCII characters without spaces")
        }
    }

    /** Step 1: claim the key and insert the PENDING user, or find what the key already produced. */
    private fun begin(command: ProvisionUserCommand): Start {
        val gym = gyms.findById(command.gymId) ?: throw ProvisioningException.GymNotFound()
        val id = UserId(UUID.randomUUID())
        val earlier = keys.claim(command.gymId, command.idempotencyKey, fingerprint(command), id)
        if (earlier == null) {
            // Both refusals roll the claim back: a refused request leaves nothing behind, not even its key. A key nobody
            // claimed answers as the gym refusals do (a replay of nothing), so a password-less probe learns nothing about the gym.
            if (command.passwordSource == PasswordSource.Absent) throw RegistrationUnavailableException()
            if (command.origin == UserOrigin.SELF && users.countOpenSelfRegistrations(command.gymId) >= SELF_REGISTRATION_CAP) {
                throw ProvisioningException.QueueFull()
            }
            try {
                users.insertPending(id, command.gymId, command.role, command.username, command.displayName, command.membershipValidUntil, command.origin)
            } catch (e: DuplicateUsernameException) {
                throw ProvisioningException.UsernameTaken()
            }
            return Start.Register(checkNotNull(users.findById(id)), gym.code)
        }
        if (earlier.fingerprint != fingerprint(command)) throw ProvisioningException.IdempotencyKeyReused()
        // The row lock queues concurrent retries of one key; the conditional resume then lets exactly one
        // of them take the user over. Everyone else sees what the winner left and replays it.
        val user = checkNotNull(users.findByIdForUpdate(earlier.userId)) { "Idempotency key points at a missing user" }
        if (!users.resume(user.id, pendingTimeout)) return Start.Existing(user)
        // Taking the account over needs a password: refusing here rolls the takeover back, the row stays as it was.
        if (command.passwordSource == PasswordSource.Absent) throw ProvisioningException.Invalid(PASSWORD_REQUIRED)
        events.publishEvent(UserChanged(user.id))
        // Re-read so the fence is the version this takeover produced; an older request still holds a smaller one.
        return Start.Register(checkNotNull(users.findById(user.id)), gym.code)
    }

    /** Step 2 and 3: create the Clerk user (retrying rejected passwords), then link it locally. */
    private fun registerWithClerk(user: AppUser, gymCode: String, source: PasswordSource): ProvisionResult {
        // Whatever happens below, the user must not stay PENDING without anyone driving it: every path that
        // settles its state sets `settled`, and the finally block marks it FAILED when none did.
        var settled = false
        try {
            val result = attemptClerkCreation(user, gymCode, source)
            settled = true
            return result
        } catch (e: ProvisioningException) {
            settled = true // these are only thrown after the state was settled (FAILED, removed or replayed)
            throw e
        } catch (e: RuntimeException) {
            settled = true
            throw failed(user, e)
        } finally {
            if (!settled) markFailedBestEffort(user)
        }
    }

    private fun attemptClerkCreation(user: AppUser, gymCode: String, source: PasswordSource): ProvisionResult {
        val clerkUsername = "${gymCode}_${user.username}"
        repeat(MAX_ATTEMPTS) {
            val password = when (source) {
                PasswordSource.Generated -> passwords.generate()
                is PasswordSource.Supplied -> source.value
                // begin() refuses every request that would get here without a password.
                PasswordSource.Absent -> error("A registration without a password cannot create an account")
            }
            val result = try {
                identity.createUser(clerkUsername, password, user.id)
            } catch (e: IdentityProviderUnavailableException) {
                throw failed(user, e)
            }
            when (result) {
                // A generated password is shown once; the member's own is not ours to return.
                is CreateUserResult.Created -> return link(user, result.providerUserId, password.takeIf { source == PasswordSource.Generated })
                CreateUserResult.PasswordRejected -> if (source is PasswordSource.Supplied) {
                    // The member's own password is not ours to replace: they must pick another one.
                    removeLocal(user)
                    throw ProvisioningException.PasswordRejected()
                }
                CreateUserResult.UsernameRejected -> {
                    removeLocal(user)
                    throw ProvisioningException.UsernameRejected()
                }
                CreateUserResult.UsernameTaken -> if (!replaceOwnClerkUser(user)) return supersededReplay(user)
            }
        }
        removeLocal(user)
        throw ProvisioningException.Unavailable("Clerk rejected every generated password")
    }

    /**
     * A Clerk user tagged with our id is a leftover of an answer we never received: its password is unknown.
     * Returns false, deleting nothing, when this request no longer owns the user: that Clerk user then belongs
     * to the request that took the user over. (The check and the delete are two steps, so a takeover in
     * between is still possible; the window is the Clerk round trip instead of a whole request.)
     */
    private fun replaceOwnClerkUser(user: AppUser): Boolean {
        try {
            val own = identity.findByExternalId(user.id)
            if (own == null) {
                removeLocal(user)
                throw ProvisioningException.UsernameTaken()
            }
            if (!stillOwns(user)) return false
            identity.deleteUser(own)
            return true
        } catch (e: IdentityProviderUnavailableException) {
            throw failed(user, e)
        }
    }

    private fun stillOwns(user: AppUser): Boolean =
        tx.execute { users.findById(user.id) }?.let { it.version == user.version && it.status == UserStatus.PENDING } == true

    /** Another request took the user over; its state is the winner's, so this one only reports it. */
    private fun supersededReplay(user: AppUser): ProvisionResult {
        val current = tx.execute { users.findById(user.id) }
            ?: throw ProvisioningException.Unavailable("Provisioning was superseded by another request")
        return ProvisionResult.Replayed(current)
    }

    private fun link(user: AppUser, providerUserId: String, password: String?): ProvisionResult {
        var linked: AppUser? = null
        try {
            tx.executeWithoutResult {
                if (users.activate(user.id, providerUserId, user.version)) {
                    // What the statement settled the row to depends on its origin, so the row is read back, not assumed.
                    linked = checkNotNull(users.findById(user.id))
                    events.publishEvent(UserChanged(user.id))
                }
            }
        } catch (e: RuntimeException) {
            // The exception may have come after the server committed (for example from commit itself), so the
            // outcome is read back before compensating: a user settled for its origin (ACTIVE, or AWAITING_APPROVAL
            // for a self-registration) that holds this Clerk id keeps its Clerk user.
            val current = runCatching { tx.execute { users.findById(user.id) } }
            if (current.isFailure) {
                // Cannot tell. Deleting a live Clerk user is worse than leaving an orphan: the reconciler finds it by
                // external_id and a PENDING user is resumed after the timeout.
                logger.warn("Could not verify the outcome of linking user {}: {}", user.id, e.javaClass.simpleName)
                throw ProvisioningException.Unavailable("Could not confirm the account was created")
            }
            val settledTo = settledStatus(user.origin)
            // A self-registration the admin approved before the read-back is ACTIVE; it is just as committed.
            val committed = current.getOrNull()?.takeIf { (it.status == settledTo || (user.origin == UserOrigin.SELF && it.status == UserStatus.ACTIVE)) && it.clerkUserId == providerUserId }
            if (committed == null) {
                // The Clerk user must not outlive a failed local write; if even that fails the reconciler finds it by external_id.
                runCatching { identity.deleteUser(providerUserId) }.onFailure { logger.warn("Could not delete Clerk user of {}: {}", user.id, it.javaClass.simpleName) }
                throw failed(user, e)
            }
            linked = committed
        }
        val settled = linked ?: return lostRace(user, providerUserId)
        return ProvisionResult.Created(settled, password)
    }

    /** The status [AppUserRepository.activate] settles a user of [origin] to. */
    private fun settledStatus(origin: UserOrigin) = when (origin) {
        UserOrigin.ADMIN -> UserStatus.ACTIVE
        UserOrigin.SELF -> UserStatus.AWAITING_APPROVAL
    }

    /**
     * Another request linked the user first (a takeover of a stale PENDING user overlapped with us).
     * Only the Clerk user THIS request created is deleted; the user's state belongs to the winner, so
     * the outcome is a replay of whatever it is now.
     */
    private fun lostRace(user: AppUser, ourProviderUserId: String): ProvisionResult {
        runCatching { identity.deleteUser(ourProviderUserId) }
            .onFailure { logger.warn("Could not delete Clerk user of {}: {}", user.id, it.javaClass.simpleName) }
        return supersededReplay(user)
    }

    /** Marks the user FAILED for the reconciler and returns the retryable error to throw. */
    private fun failed(user: AppUser, cause: Exception): ProvisioningException.Unavailable {
        if (cause is IdentityProviderMisconfiguredException) logger.error("Provisioning of user {} failed: {}", user.id, cause.message)
        logger.warn("Provisioning of user {} failed: {}", user.id, cause.javaClass.simpleName)
        markFailedBestEffort(user)
        return ProvisioningException.Unavailable("Identity provider unavailable")
    }

    private fun markFailedBestEffort(user: AppUser) {
        runCatching {
            tx.executeWithoutResult {
                // Fenced: a user that another request took over is no longer ours to fail.
                if (users.setStatus(user.id, UserStatus.FAILED, user.version)) events.publishEvent(UserChanged(user.id))
            }
        }.onFailure { logger.warn("Could not mark user {} FAILED: {}", user.id, it.javaClass.simpleName) }
    }

    /** Compensation for a definitive failure: nothing of this request may remain (fenced, like every state change). */
    private fun removeLocal(user: AppUser) {
        runCatching {
            tx.executeWithoutResult {
                if (users.delete(user.id, user.version)) events.publishEvent(UserChanged(user.id))
            }
        }.onFailure { logger.warn("Could not remove user {}: {}", user.id, it.javaClass.simpleName) }
    }

    private fun fingerprint(command: ProvisionUserCommand) = requestFingerprint(command)

    private sealed interface Start {
        data class Existing(val user: AppUser) : Start
        data class Register(val user: AppUser, val gymCode: String) : Start
    }

    private companion object {
        const val MAX_ATTEMPTS = 3

        /** Open self-registrations a gym accepts before refusing more (design D10). */
        const val SELF_REGISTRATION_CAP = 50L

        const val PASSWORD_REQUIRED = "A password is required"

        /** Mirrors the `idempotency_key_length` check of the table. */
        const val MAX_KEY_LENGTH = 255

        /** Namespace of the superadmin's keys within a gym; printable ASCII, so a prefixed key stays a valid key. */
        const val PLATFORM_KEY_PREFIX = "platform:"

        /** Namespace of the public registration keys within a gym, apart from the admin's and the superadmin's. */
        const val REGISTRATION_KEY_PREFIX = "registration:"

        /** Visible ASCII only: no whitespace, control or non-ASCII characters, so a key is safe in headers, logs and storage. */
        val PRINTABLE_ASCII = '!'..'~'
        val PROVISIONABLE_ROLES = setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN)
        val logger = LoggerFactory.getLogger(ProvisionUserUseCase::class.java)
    }
}
