package com.stratai.gym.saas.body.application

import com.stratai.gym.saas.body.domain.BodyRules
import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.api.MemberAccess
import com.stratai.gym.saas.identity.api.MemberAccessReader
import com.stratai.gym.saas.media.api.MediaDiscarder
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.shared.UserId
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Who may read or write the body data and the photos of a member (body-tracking: Privacy and access). The member, their
 * assigned trainer and the admin of their gym read; only the member writes. A SUPERADMIN is refused outright, and a member
 * the caller may not reach looks as if it did not exist, in this gym or another.
 */
@Component
class MemberBodyAccess(private val members: MemberAccessReader) {

    fun readable(memberId: UserId): MemberAccess = resolve(memberId, READERS, AccessPolicy::canReadMember)

    fun writable(memberId: UserId): MemberAccess = resolve(memberId, setOf(Role.MEMBER), AccessPolicy::canWriteMemberBody)

    private fun resolve(memberId: UserId, roles: Set<Role>, allowed: (AccessPrincipal, MemberAccess) -> Boolean): MemberAccess {
        val caller = TenantContextHolder.require()
        if (caller.role !in roles) throw BodyException.NotAllowed()
        val principal = AccessPrincipal(caller.userId ?: throw BodyException.NotAllowed(), caller.gymId, caller.role)
        return members.find(memberId)?.takeIf { allowed(principal, it) } ?: throw BodyException.NotFound()
    }

    private companion object {
        val READERS = setOf(Role.MEMBER, Role.TRAINER, Role.GYM_ADMIN)
    }
}

/** A member's body data and avatar, for whoever may read it; an expired member reads too. */
@Service
@Transactional
class ViewBodyUseCase(private val access: MemberBodyAccess, private val bodies: MemberBodyRepository, private val media: MediaReader) {
    fun view(memberId: UserId): MemberBodyView {
        access.readable(memberId)
        return bodies.find(memberId)?.withAvatarUrl(media) ?: throw BodyException.NotFound()
    }
}

private fun MemberBody.withAvatarUrl(media: MediaReader) = MemberBodyView(this, avatarMediaId?.let(media::signedGetUrl))

/**
 * The member sets their own height, weights and avatar; the values left out stay as they were. The avatar must be their
 * own READY AVATAR upload. A replaced avatar is discarded (row now, object after the commit, see [MediaDiscarder]).
 */
@Service
@Transactional
class UpdateBodyUseCase(
    private val access: MemberBodyAccess,
    private val bodies: MemberBodyRepository,
    private val media: MediaReader,
    private val discarder: MediaDiscarder,
) {
    fun update(memberId: UserId, change: BodyChange): MemberBodyView {
        access.writable(memberId)
        change.avatarMediaId?.let { id ->
            val found = media.find(id)
            if (found == null || !found.ready || found.purpose != MediaPurpose.AVATAR || found.ownerUserId != memberId) {
                throw BodyException.Invalid("avatarMediaId must be a completed AVATAR upload of the member")
            }
        }
        change.heightCm?.let { BodyRules.heightProblem(it) }?.let { throw BodyException.Invalid(it) }
        change.startWeightKg?.let { BodyRules.weightProblem(it, "startWeightKg") }?.let { throw BodyException.Invalid(it) }
        change.currentWeightKg?.let { BodyRules.weightProblem(it, "currentWeightKg") }?.let { throw BodyException.Invalid(it) }
        change.targetWeightKg?.let { BodyRules.weightProblem(it, "targetWeightKg") }?.let { throw BodyException.Invalid(it) }
        val previousAvatar = change.avatarMediaId?.let { bodies.find(memberId)?.avatarMediaId }
        val updated = bodies.update(memberId, change) ?: throw BodyException.NotFound()
        if (previousAvatar != null && previousAvatar != updated.avatarMediaId) discarder.discard(previousAvatar, MediaPurpose.AVATAR, memberId)
        return updated.withAvatarUrl(media)
    }
}
