package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymFields
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Fields a gym's own admin may change; a null field stays as it is. Timezone, code, status and validity are the platform's. */
data class UpdateOwnGymCommand(
    val name: String? = null,
    val language: String? = null,
    val logoMediaId: UUID? = null,
    val memberSelfRegistration: Boolean? = null,
)

/**
 * A gym's own admin edits the name, language, logo and member self-registration setting of their gym (tenant-management: Branding and
 * language). Turning the setting off stops new registrations at once and leaves every existing user as it is.
 *
 * The gym is the one of the caller's tenant context and nothing a client sends can aim elsewhere; row level security
 * backs that up and a database trigger refuses a change of the platform's columns. The role is decided before
 * anything is read. The logo is uploaded through the media endpoints and linked here by its media id, which must be a
 * completed logo of this gym. The timezone cannot change here, so no principal cache needs to be dropped.
 */
@Service
@Transactional
class UpdateOwnGymUseCase(private val gyms: GymRepository, private val media: MediaReader) {
    fun update(command: UpdateOwnGymCommand): Gym {
        val caller = TenantContextHolder.get()
        val gymId = caller?.gymId?.takeIf { caller.role == Role.GYM_ADMIN } ?: throw GymException.NotAllowed()
        val current = gyms.findByIdForUpdate(gymId) ?: throw GymException.NotFound()
        val updated = try {
            current.copy(
                name = command.name?.let(GymFields::name) ?: current.name,
                language = command.language?.let(GymFields::language) ?: current.language,
                logoMediaId = command.logoMediaId ?: current.logoMediaId,
                memberSelfRegistration = command.memberSelfRegistration ?: current.memberSelfRegistration,
            )
        } catch (e: IllegalArgumentException) {
            throw GymException.Invalid(e.message.orEmpty())
        }
        command.logoMediaId?.let { media.requireLogoOf(gymId, it) }
        gyms.updateBranding(gymId, updated.name, updated.language, updated.logoMediaId, updated.memberSelfRegistration)
        return updated
    }
}
