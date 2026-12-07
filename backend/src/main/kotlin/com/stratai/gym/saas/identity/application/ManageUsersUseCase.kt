package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Why a gym admin's operation on a user failed; each case maps to its own API error in the adapter. */
sealed class ManageUserException(message: String) : RuntimeException(message) {
    /** No such user in the caller's gym (another gym's user is indistinguishable from a missing one). */
    class NotFound : ManageUserException("Not found")

    /** The caller may not do this to this user. */
    class NotAllowed : ManageUserException("Not allowed")

    /** The request is malformed; the message is safe to show the caller. */
    class Invalid(message: String) : ManageUserException(message)

    /** The user's state does not allow it, or it changed meanwhile; the message is safe to show the caller. */
    class Conflict(message: String) : ManageUserException(message)

    /** The identity provider or the local write failed; the request may be retried. */
    class Unavailable(message: String) : ManageUserException(message)
}

/** One page of users and how many matched in all. */
data class UserPage(val items: List<UserDetail>, val total: Long, val limit: Int, val offset: Int)

/** The caller as a gym admin; anyone else is refused before anything is looked up, so nothing leaks about which ids exist. */
internal fun requireGymAdmin(): AccessPrincipal {
    val context = TenantContextHolder.require()
    val principal = AccessPrincipal(context.userId ?: throw ManageUserException.NotAllowed(), context.gymId, context.role)
    if (!AccessPolicy.canManageUsers(principal)) throw ManageUserException.NotAllowed()
    return principal
}

/**
 * The trainer or member [id] of the admin's own gym. Another gym's user (hidden by row level security and checked
 * again) is not found; an admin of the caller's own gym is refused.
 */
internal fun AppUserRepository.findManaged(principal: AccessPrincipal, id: UserId): UserDetail {
    val detail = findDetail(id)?.takeIf { it.user.gymId == principal.gymId } ?: throw ManageUserException.NotFound()
    if (!AccessPolicy.canManageUser(principal, detail.user.gymId, detail.user.role)) throw ManageUserException.NotAllowed()
    return detail
}

/**
 * A gym admin lists, reads and renames the trainers and members of their own gym (account-provisioning: Deactivate and
 * delete users; identity-access: Tenant isolation). The gym always comes from the caller's tenant, never from the request.
 */
@Service
@Transactional
class ManageUsersUseCase(
    private val users: AppUserRepository,
    private val events: ApplicationEventPublisher,
) {
    fun list(role: Role?, status: UserStatus?, text: String?, limit: Int, offset: Int): UserPage {
        val principal = requireGymAdmin()
        if (role != null && role !in setOf(Role.TRAINER, Role.MEMBER)) throw ManageUserException.Invalid("Only TRAINER and MEMBER users are listed")
        if (limit !in 1..MAX_LIMIT) throw ManageUserException.Invalid("limit must be between 1 and $MAX_LIMIT")
        if (offset < 0) throw ManageUserException.Invalid("offset must not be negative")
        val search = text?.trim()?.takeIf { it.isNotEmpty() }
        if (search != null && search.length > MAX_SEARCH) throw ManageUserException.Invalid("q must have at most $MAX_SEARCH characters")
        val filter = UserFilter(role, status, search, limit, offset)
        val gymId: GymId = checkNotNull(principal.gymId)
        return UserPage(users.search(gymId, filter), users.count(gymId, filter), limit, offset)
    }

    fun get(id: UserId): UserDetail = users.findManaged(requireGymAdmin(), id)

    /** Replaces the display name and announces the change so cached views of the user are dropped. */
    fun rename(id: UserId, displayName: String?): UserDetail {
        val principal = requireGymAdmin()
        val name = displayName?.trim().orEmpty()
        if (name.isEmpty() || name.length > MAX_DISPLAY_NAME) throw ManageUserException.Invalid("displayName must have 1 to $MAX_DISPLAY_NAME characters")
        users.findManaged(principal, id)
        val renamed = users.updateDisplayName(id, checkNotNull(principal.gymId), name) ?: throw ManageUserException.NotFound()
        events.publishEvent(UserChanged(id))
        return renamed
    }

    private companion object {
        const val MAX_LIMIT = 100
        const val MAX_SEARCH = 100
        const val MAX_DISPLAY_NAME = 100
    }
}
