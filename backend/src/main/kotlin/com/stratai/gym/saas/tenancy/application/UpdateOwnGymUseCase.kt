package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymFields
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Fields a gym's own admin may change; a null field stays as it is. Timezone, code, status and validity are the platform's. */
data class UpdateOwnGymCommand(val name: String? = null, val language: String? = null)

/**
 * A gym's own admin edits the name and language of their gym (tenant-management: Branding and language).
 *
 * The gym is the one of the caller's tenant context and nothing a client sends can aim elsewhere; row level security
 * backs that up and a database trigger refuses a change of the platform's columns. The role is decided before
 * anything is read. The logo is not part of this operation: media is stored and linked to the gym by the media
 * endpoints. The timezone cannot change here, so no principal cache needs to be dropped.
 */
@Service
@Transactional
class UpdateOwnGymUseCase(private val gyms: GymRepository) {
    fun update(command: UpdateOwnGymCommand): Gym {
        val caller = TenantContextHolder.get()
        val gymId = caller?.gymId?.takeIf { caller.role == Role.GYM_ADMIN } ?: throw GymException.NotAllowed()
        val current = gyms.findByIdForUpdate(gymId) ?: throw GymException.NotFound()
        val updated = try {
            current.copy(
                name = command.name?.let(GymFields::name) ?: current.name,
                language = command.language?.let(GymFields::language) ?: current.language,
            )
        } catch (e: IllegalArgumentException) {
            throw GymException.Invalid(e.message.orEmpty())
        }
        gyms.updateBranding(gymId, updated.name, updated.language)
        return updated
    }
}
