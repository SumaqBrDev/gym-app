package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.UserStatus
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The caller as the local database knows them; nothing here comes from a token claim except the `sub` that found it. */
data class MeProfile(
    val id: UserId,
    val role: Role,
    val gymId: GymId?,
    val displayName: String,
    val locale: String,
    val gym: GymBranding?,
    val mustChangePassword: Boolean,
)

/**
 * Resolves the caller of `GET /me` from the verified Clerk `sub` (identity-access: Local user mapping).
 *
 * The lookup spans tenants, so it needs the `SYSTEM` database role, and the tenant context is read
 * when the transaction BEGINS. That makes it the caller's job to bind it before invoking this use
 * case; binding it inside would be too late. The web adapter does so today, and the principal
 * resolution filter (task 3.4) will take that over.
 */
@Service
@Transactional
class GetMeUseCase(
    private val users: AppUserRepository,
    private val gyms: GymBrandingReader,
) {
    /**
     * The profile mapped to [clerkUserId], or null when the Clerk user has no local user or the
     * user is not ACTIVE: both are refused, and callers must not tell the two apart.
     */
    fun getMe(clerkUserId: String): MeProfile? {
        val user = users.findByClerkUserId(clerkUserId)?.takeIf { it.status == UserStatus.ACTIVE } ?: return null
        val gym = user.gymId?.let { gymId -> checkNotNull(gyms.findById(gymId)) { "User ${user.id} references a gym that cannot be read" } }
        return MeProfile(
            id = user.id,
            role = user.role,
            gymId = user.gymId,
            displayName = user.displayName,
            locale = gym?.language ?: DEFAULT_LOCALE,
            gym = gym,
            mustChangePassword = user.mustChangePassword,
        )
    }

    private companion object {
        /** The superadmin belongs to no gym, so there is no gym language to inherit. */
        const val DEFAULT_LOCALE = "en"
    }
}
