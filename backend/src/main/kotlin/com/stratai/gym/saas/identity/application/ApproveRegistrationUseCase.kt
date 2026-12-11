package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserOrigin
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * A gym admin approves or rejects the self-registrations of their own gym (member-self-registration: Approve and
 * reject). Both only change local state, in one transaction and under the version fence of the locked row; neither
 * calls the identity provider. Each publishes [UserChanged] so the cached principal is evicted and the member's next
 * request sees the new status. Repeating the transition that already happened answers the user again; any other
 * source state is a conflict.
 */
@Service
@Transactional
class ApproveRegistrationUseCase(
    private val users: AppUserRepository,
    private val events: ApplicationEventPublisher,
) {
    /** AWAITING_APPROVAL becomes ACTIVE with [validUntil] as the last day the member may write; `approved_at` is set in the same statement. */
    fun approve(id: UserId, validUntil: LocalDate?): UserDetail {
        val principal = requireGymAdmin()
        if (validUntil == null || validUntil < ManageMembersUseCase.EARLIEST || validUntil > ManageMembersUseCase.LATEST) {
            throw ManageUserException.Invalid("membershipValidUntil must be a date between ${ManageMembersUseCase.EARLIEST} and ${ManageMembersUseCase.LATEST}")
        }
        users.findManaged(principal, id)
        val user = lockSelfRegistration(id)
        if (user.status == UserStatus.ACTIVE && user.approvedAt != null) return users.findManaged(principal, id)
        if (user.status != UserStatus.AWAITING_APPROVAL) throw notPending()
        if (!users.approve(id, user.version)) throw ManageUserException.Conflict("The request changed meanwhile; retry")
        if (!users.setMembershipValidUntil(id, checkNotNull(principal.gymId), validUntil)) throw ManageUserException.NotFound()
        events.publishEvent(UserChanged(id))
        return users.findManaged(principal, id)
    }

    /** AWAITING_APPROVAL becomes REJECTED; the row stays and keeps reserving its username until an admin deletes it. */
    fun reject(id: UserId): UserDetail {
        val principal = requireGymAdmin()
        users.findManaged(principal, id)
        val user = lockSelfRegistration(id)
        if (user.status == UserStatus.REJECTED) return users.findManaged(principal, id)
        if (user.status != UserStatus.AWAITING_APPROVAL) throw notPending()
        if (!users.setStatus(id, UserStatus.REJECTED, user.version)) throw ManageUserException.Conflict("The request changed meanwhile; retry")
        events.publishEvent(UserChanged(id))
        return users.findManaged(principal, id)
    }

    /** The locked row, decided on again: its role or origin may have changed since the unlocked read, and only a member's SELF registration qualifies. */
    private fun lockSelfRegistration(id: UserId) = (users.findByIdForUpdate(id) ?: throw ManageUserException.NotFound()).also { user ->
        val principal = requireGymAdmin()
        if (!AccessPolicy.canManageUser(principal, user.gymId, user.role)) throw ManageUserException.NotAllowed()
        if (user.role != Role.MEMBER || user.origin != UserOrigin.SELF) throw notPending()
    }

    private fun notPending() = ManageUserException.Conflict("The user is not a self-registration awaiting approval")
}
