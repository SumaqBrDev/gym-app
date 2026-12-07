package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** How long a member's membership runs and whether, on the calendar of their gym, it has ended. */
data class MembershipStatus(val validUntil: LocalDate, val expired: Boolean)

/** The caller as the local database knows them; nothing here comes from a token claim except the `sub` that found it. */
data class MeProfile(
    val id: UserId,
    val role: Role,
    val gymId: GymId?,
    val displayName: String,
    val locale: String,
    val gym: GymBranding?,
    val mustChangePassword: Boolean,
    /** Only for a MEMBER. */
    val membership: MembershipStatus? = null,
    /** Only for a MEMBER who follows a program. */
    val activeProgramId: UUID? = null,
)

/**
 * Resolves the caller of `GET /me` from the verified Clerk `sub` (identity-access: Local user mapping).
 *
 * It runs under the tenant context the principal resolution filter bound for the request: the
 * caller's own gym (or the platform context for the superadmin), so row level security applies.
 */
@Service
@Transactional
class GetMeUseCase(
    private val users: AppUserRepository,
    private val gyms: GymBrandingReader,
    private val media: MediaReader,
    private val clock: Clock,
) {
    /**
     * The profile mapped to [clerkUserId], or null when the Clerk user has no local user or the
     * user is not ACTIVE: both are refused, and callers must not tell the two apart.
     */
    fun getMe(clerkUserId: String): MeProfile? {
        val user = users.findByClerkUserId(clerkUserId)?.takeIf { it.status == UserStatus.ACTIVE } ?: return null
        val gym = user.gymId?.let { gymId -> checkNotNull(gyms.findById(gymId)) { "User ${user.id} references a gym that cannot be read" } }
            ?.let { branding -> branding.copy(logoUrl = branding.logoMediaId?.let(media::signedGetUrl)) }
        val member = if (user.role == Role.MEMBER) users.findDetail(user.id) else null
        return MeProfile(
            id = user.id,
            role = user.role,
            gymId = user.gymId,
            displayName = user.displayName,
            locale = gym?.language ?: DEFAULT_LOCALE,
            gym = gym,
            mustChangePassword = user.mustChangePassword,
            membership = member?.membershipValidUntil?.let { validUntil -> membershipOf(validUntil, gym) },
            activeProgramId = member?.activeProgramId,
        )
    }

    /** Same rule as the request gate (MEMBERSHIP_EXPIRED): expired once today, in the gym's timezone, is past the last valid day. */
    private fun membershipOf(validUntil: LocalDate, gym: GymBranding?): MembershipStatus {
        val zone = gym?.let { ZoneId.of(it.timezone) } ?: clock.zone
        return MembershipStatus(validUntil, LocalDate.now(clock.withZone(zone)) > validUntil)
    }

    private companion object {
        /** The superadmin belongs to no gym, so there is no gym language to inherit. */
        const val DEFAULT_LOCALE = "en"
    }
}
