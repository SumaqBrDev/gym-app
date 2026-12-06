package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymFields
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Fields a gym's own admin may change; a null field stays as it is. Code, status and validity are not editable here. */
data class UpdateOwnGymCommand(val name: String? = null, val language: String? = null, val timezone: String? = null)

/**
 * A gym's own admin edits the branding and language of their gym (tenant-management: Branding and language).
 *
 * The gym is the one of the caller's tenant context and nothing a client sends can aim elsewhere; row level security
 * backs that up. The role is decided before anything is read. The logo is not part of this operation: media is stored
 * and linked to the gym by the media endpoints.
 *
 * The gym's timezone decides on which day it expires, so a timezone change publishes [GymStatusChanged]: the principal
 * cache drops that gym's users once this transaction commits.
 */
@Service
@Transactional
class UpdateOwnGymUseCase(
    private val gyms: GymRepository,
    private val events: ApplicationEventPublisher,
) {
    fun update(command: UpdateOwnGymCommand): Gym {
        val caller = TenantContextHolder.get()
        val gymId = caller?.gymId?.takeIf { caller.role == Role.GYM_ADMIN } ?: throw GymException.NotAllowed()
        val current = gyms.findByIdForUpdate(gymId) ?: throw GymException.NotFound()
        val updated = try {
            current.copy(
                name = command.name?.let(GymFields::name) ?: current.name,
                language = command.language?.let(GymFields::language) ?: current.language,
                timezone = command.timezone?.let(GymFields::timezone) ?: current.timezone,
            )
        } catch (e: IllegalArgumentException) {
            throw GymException.Invalid(e.message.orEmpty())
        }
        gyms.update(updated)
        if (updated.timezone != current.timezone) events.publishEvent(GymStatusChanged(gymId))
        return updated
    }
}
