package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.PasswordGenerator
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.CoordinatorUseCase
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.slf4j.LoggerFactory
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

    /** A superadmin exists already; nothing was changed. */
    data object AlreadyExists : BootstrapResult
}

/**
 * Creates the first platform SUPERADMIN (design D10): no gym, Clerk username `platform_{username}`. It is the only
 * way to get one, so it is meant to be run once from the command line; running it again changes nothing.
 *
 * Local-first like provisioning (PENDING row, Clerk user tagged with its id, then ACTIVE) but without a retry or
 * resume path: any failure removes what was created (the Clerk user too, when it is ours) and is rethrown, so the
 * command simply runs again. A user stranded by a crash is settled by the reconciler. Runs as `SYSTEM`; the
 * generated password is never logged.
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
) {
    /**
     * @throws IllegalArgumentException the username or display name is malformed; nothing was written
     * @throws IllegalStateException Clerk holds the username for someone else or rejected every password
     * @throws IdentityProviderUnavailableException Clerk could not be reached
     */
    fun bootstrap(username: String, displayName: String): BootstrapResult {
        val name = username.trim().lowercase()
        require(USERNAME_FORMAT.matches(name)) { "The superadmin username must be 3-30 lowercase letters, digits or dots" }
        require(displayName.isNotBlank()) { "A display name is required" }
        val user = begin(name, displayName.trim()) ?: return BootstrapResult.AlreadyExists
        try {
            return register(user)
        } catch (e: RuntimeException) {
            removeLocal(user)
            throw e
        }
    }

    /** Inserts the PENDING superadmin unless one exists (a concurrent run that won the username counts as existing). */
    private fun begin(username: String, displayName: String): AppUser? {
        val id = UserId(UUID.randomUUID())
        return try {
            asSystem {
                if (users.superadminExists()) {
                    null
                } else {
                    users.insertPendingSuperadmin(id, username, displayName)
                    checkNotNull(users.findById(id))
                }
            }
        } catch (e: DuplicateUsernameException) {
            null
        }
    }

    private fun register(user: AppUser): BootstrapResult {
        val clerkUsername = "$CLERK_PREFIX${user.username}"
        repeat(MAX_ATTEMPTS) {
            val password = passwords.generate()
            when (val result = identity.createUser(clerkUsername, password, user.id)) {
                is CreateUserResult.Created -> return link(user, result.providerUserId, password)
                CreateUserResult.PasswordRejected -> Unit
                CreateUserResult.UsernameTaken -> throw IllegalStateException("Clerk already holds the user $clerkUsername")
            }
        }
        throw IllegalStateException("Clerk rejected every generated password")
    }

    private fun link(user: AppUser, providerUserId: String, password: String): BootstrapResult {
        val linked = try {
            asSystem { users.activate(user.id, providerUserId, user.version).also { if (it) events.publishEvent(UserChanged(user.id)) } }
        } catch (e: RuntimeException) {
            deleteClerkUser(user, providerUserId)
            throw e
        }
        if (linked != true) {
            deleteClerkUser(user, providerUserId)
            throw IllegalStateException("The superadmin was changed while it was being created")
        }
        return BootstrapResult.Created(
            user.copy(clerkUserId = providerUserId, status = UserStatus.ACTIVE, mustChangePassword = true),
            password,
        )
    }

    /** The Clerk user must not outlive the local write that failed; if even that fails the reconciler finds it by external id. */
    private fun deleteClerkUser(user: AppUser, providerUserId: String) {
        runCatching { identity.deleteUser(providerUserId) }
            .onFailure { logger.warn("Could not delete Clerk user of {}: {}", user.id, it.javaClass.simpleName) }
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
