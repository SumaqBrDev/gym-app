package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.PasswordGenerator
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.Duration
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

sealed interface BootstrapResult {
    /** The superadmin was created; [initialPassword] is shown this once and never stored. */
    data class Created(val user: AppUser, val initialPassword: String) : BootstrapResult {
        /** A data class would print the password; nothing that logs a result may ever see it. */
        override fun toString() = "Created(user=${user.id})"
    }

    /** A superadmin bootstrap is in flight or failed recently and is not settled yet; nothing was changed. */
    data class InProgress(val retryAfter: Duration) : BootstrapResult

    /** A superadmin exists already; nothing was changed. */
    data object AlreadyExists : BootstrapResult
}

/**
 * The superadmin could not be created and the Clerk user made for it could not be deleted either. The local row was
 * kept as FAILED so the next run, after the pending timeout, finds and removes both. The message is safe to print.
 */
class BootstrapCleanupException(message: String) : IllegalStateException(message)

/**
 * Creates the first platform SUPERADMIN (design D10): no gym, Clerk username `platform_{username}`. It is the only
 * way to get one, so it is meant to be run once from the command line; running it again changes nothing.
 *
 * Local-first like provisioning (PENDING row, Clerk user tagged with its id, then ACTIVE) but without a retry or
 * resume path: any failure removes what was created (the Clerk user too, when it is ours) and is rethrown, so the
 * command simply runs again. The reconciler never touches SUPERADMIN rows; this command settles its own leftovers:
 * a PENDING or FAILED superadmin older than the pending timeout is cleaned up (Clerk user found by external id,
 * then the row) before a new one is created, and a younger one is reported as [BootstrapResult.InProgress].
 * Concurrent runs queue on an advisory lock around the check and insert. Runs as `SYSTEM`; the generated password
 * is never logged.
 */
@Service
@CoordinatorUseCase
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class BootstrapSuperadminUseCase(
    private val users: AppUserRepository,
    private val identity: IdentityProvider,
    private val passwords: PasswordGenerator,
    private val events: ApplicationEventPublisher,
    private val tx: TransactionTemplate,
    @Value("\${identity.provisioning.pending-timeout:PT2M}") private val staleAfter: Duration,
) {
    /**
     * @throws IllegalArgumentException the username or display name is malformed; nothing was written
     * @throws IllegalStateException Clerk holds the username for someone else or rejected every password
     * @throws BootstrapCleanupException the Clerk user created could not be deleted; the row is kept FAILED
     * @throws IdentityProviderUnavailableException Clerk could not be reached
     */
    fun bootstrap(username: String, displayName: String): BootstrapResult {
        val name = username.trim().lowercase()
        require(USERNAME_FORMAT.matches(name)) { "The superadmin username must be 3-30 lowercase letters, digits or dots" }
        require(displayName.isNotBlank()) { "A display name is required" }
        removeStale()
        val user = when (val start = begin(name, displayName.trim())) {
            is Start.Done -> return start.result
            is Start.Ready -> start.user
        }
        try {
            return register(user)
        } catch (e: BootstrapCleanupException) {
            markFailed(user)
            throw e
        } catch (e: RuntimeException) {
            removeLocal(user)
            throw e
        }
    }

    private sealed interface Start {
        class Ready(val user: AppUser) : Start
        class Done(val result: BootstrapResult) : Start
    }

    /** Removes the leftovers of earlier runs that nothing else will settle: the Clerk user tagged with the row (if any), then the row. */
    private fun removeStale() {
        for (stale in asSystem { users.findStaleSuperadmins(staleAfter) }.orEmpty()) {
            identity.findByExternalId(stale.id)?.let { identity.deleteUser(it) }
            // Fenced: a run that changed the row meanwhile keeps it.
            asSystem { users.delete(stale.id, stale.version) }
        }
    }

    /**
     * Inserts the PENDING superadmin unless one exists. The advisory lock makes the check and the insert one step
     * across processes: the run that gets the lock second finds the first one's row.
     */
    private fun begin(username: String, displayName: String): Start {
        val id = UserId(UUID.randomUUID())
        return checkNotNull(
            asSystem {
                users.lockSuperadminBootstrap()
                val statuses = users.superadminStatuses()
                when {
                    statuses.any { it != UserStatus.PENDING && it != UserStatus.FAILED } -> Start.Done(BootstrapResult.AlreadyExists)
                    statuses.isNotEmpty() -> Start.Done(BootstrapResult.InProgress(staleAfter))
                    else -> {
                        users.insertPendingSuperadmin(id, username, displayName)
                        Start.Ready(checkNotNull(users.findById(id)))
                    }
                }
            },
        )
    }

    private fun register(user: AppUser): BootstrapResult {
        val clerkUsername = "$CLERK_PREFIX${user.username}"
        var orphanCleared = false
        var rejections = 0
        while (rejections < MAX_ATTEMPTS) {
            val password = passwords.generate()
            when (val result = identity.createUser(clerkUsername, password, user.id)) {
                is CreateUserResult.Created -> return link(user, result.providerUserId, password)
                CreateUserResult.PasswordRejected -> rejections++
                CreateUserResult.UsernameTaken -> {
                    // One chance: delete the leftover of an earlier failed run, then create again.
                    check(!orphanCleared && deleteOrphan(clerkUsername)) { "Clerk already holds the user $clerkUsername" }
                    orphanCleared = true
                }
            }
        }
        throw IllegalStateException("Clerk rejected every generated password")
    }

    /**
     * Deletes the Clerk user holding [clerkUsername] only when it is provably a leftover: tagged with a local user id
     * that no local user has anymore and not linked to any local user. Anything else belongs to someone.
     */
    private fun deleteOrphan(clerkUsername: String): Boolean {
        val held = identity.findByUsername(clerkUsername) ?: return false
        val owner = held.externalId?.let { runCatching { UserId(UUID.fromString(it)) }.getOrNull() } ?: return false
        val owned = asSystem { users.findByClerkUserId(held.providerUserId) != null || users.findById(owner) != null } != false
        if (owned) return false
        identity.deleteUser(held.providerUserId)
        return true
    }

    private fun link(user: AppUser, providerUserId: String, password: String): BootstrapResult {
        val linked = try {
            asSystem { users.activate(user.id, providerUserId, user.version).also { if (it) events.publishEvent(UserChanged(user.id)) } }
        } catch (e: RuntimeException) {
            discardClerkUser(user, providerUserId, e)
        }
        if (linked != true) {
            discardClerkUser(user, providerUserId, IllegalStateException("The superadmin was changed while it was being created"))
        }
        return BootstrapResult.Created(
            user.copy(clerkUserId = providerUserId, status = UserStatus.ACTIVE, mustChangePassword = true),
            password,
        )
    }

    /** The Clerk user must not outlive the local write that failed; when it cannot be deleted the row is kept for the next run. */
    private fun discardClerkUser(user: AppUser, providerUserId: String, cause: RuntimeException): Nothing {
        val deleted = runCatching { identity.deleteUser(providerUserId) }
            .onFailure { logger.warn("Could not delete Clerk user of {}: {}", user.id, it.javaClass.simpleName) }
            .isSuccess
        if (deleted) throw cause
        throw BootstrapCleanupException(
            "The Clerk user created for the superadmin could not be deleted (${cause.javaClass.simpleName}); the local record " +
                "was kept as FAILED. Wait for the pending timeout ($staleAfter) and rerun the command to clean up and retry.",
        )
    }

    /** Keeps the row, as FAILED, so [removeStale] picks it up with its Clerk user; best effort, the row may be PENDING (stale) instead. */
    private fun markFailed(user: AppUser) {
        runCatching {
            asSystem {
                users.findById(user.id)?.takeIf { it.status == UserStatus.PENDING }
                    ?.let { users.setStatus(it.id, UserStatus.FAILED, it.version) }
            }
        }.onFailure { logger.warn("Could not mark user {} FAILED: {}", user.id, it.javaClass.simpleName) }
    }

    private fun removeLocal(user: AppUser) {
        runCatching { asSystem { users.delete(user.id, user.version) } }
            .onFailure { logger.warn("Could not remove user {}: {}", user.id, it.javaClass.simpleName) }
    }

    /** Binds SYSTEM before the transaction starts: the transaction manager reads the context when it begins. */
    private fun <T> asSystem(block: () -> T): T? = TenantContextHolder.with(SYSTEM_CONTEXT) { tx.execute { block() } }

    private companion object {
        const val CLERK_PREFIX = "platform_"
        const val MAX_ATTEMPTS = 3
        val logger = LoggerFactory.getLogger(BootstrapSuperadminUseCase::class.java)
    }
}
