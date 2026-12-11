package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.domain.UserDetail
import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserChanged
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * A gym admin assigns the members of their gym to a trainer and sets how long their membership lasts
 * (account-provisioning: Member assignment and validity). The gym always comes from the caller's tenant.
 *
 * The version of the member is deliberately NOT advanced and not used as a fence: both changes are plain overwrites of
 * what the admin last decided, and bumping it would fence out the member's own password change that is in flight.
 */
@Service
@Transactional
class ManageMembersUseCase(
    private val users: AppUserRepository,
    private val events: ApplicationEventPublisher,
) {
    /**
     * Assigns the member [memberId] to [trainerId], or clears the assignment when it is null. The trainer must be an
     * ACTIVE TRAINER of the same gym; another gym's trainer, a missing id, a member, an admin and a deactivated trainer are
     * all the same refusal. The trainer's row is locked first, so a deactivation of that trainer that is running waits
     * for this assignment (and then unassigns the member) or finishes first (and this one is refused): a member is never
     * left assigned to a deactivated trainer.
     *
     * No [UserChanged] is published: the principal that is cached for a member holds no trainer, and a trainer's access
     * to a member is decided by reading the assignment, not from a cache.
     */
    fun assignTrainer(memberId: UserId, trainerId: UserId?): UserDetail {
        val principal = requireGymAdmin()
        findMember(principal, memberId)
        if (trainerId != null) {
            val trainer = users.findByIdForUpdate(trainerId)
            if (trainer == null || trainer.gymId != principal.gymId || trainer.role != Role.TRAINER || trainer.status != UserStatus.ACTIVE) {
                throw ManageUserException.Invalid("trainerId must be an active trainer of this gym")
            }
        }
        if (!users.assignTrainer(memberId, checkNotNull(principal.gymId), trainerId)) throw ManageUserException.NotFound()
        return findMember(principal, memberId)
    }

    /**
     * Sets the last day the member may write. A past date is accepted: it is how an admin expires a membership on
     * purpose (identity-access: Member membership expiry). The date is part of the member's cached principal, so the
     * change is announced with [UserChanged].
     */
    fun setMembership(memberId: UserId, validUntil: LocalDate?): UserDetail {
        val principal = requireGymAdmin()
        if (validUntil == null || validUntil < EARLIEST || validUntil > LATEST) {
            throw ManageUserException.Invalid("validUntil must be a date between $EARLIEST and $LATEST")
        }
        findMember(principal, memberId)
        if (!users.setMembershipValidUntil(memberId, checkNotNull(principal.gymId), validUntil)) throw ManageUserException.NotFound()
        events.publishEvent(UserChanged(memberId))
        return findMember(principal, memberId)
    }

    /** A MEMBER of the caller's gym; any other id (another gym's user, a trainer, an admin, a missing one) is not found. */
    private fun findMember(principal: AccessPrincipal, id: UserId): UserDetail =
        users.findDetail(id)?.takeIf { it.user.gymId == principal.gymId && it.user.role == Role.MEMBER }
            ?: throw ManageUserException.NotFound()

    internal companion object {
        val EARLIEST: LocalDate = LocalDate.of(2000, 1, 1)
        val LATEST: LocalDate = LocalDate.of(2100, 12, 31)
    }
}
