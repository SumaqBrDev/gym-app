package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.domain.Gym
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * A gym's own admin reads their gym, including the member self-registration setting the settings page shows. The gym
 * is the one of the caller's tenant context, never a client value, and the role is decided before anything is read.
 */
@Service
@Transactional(readOnly = true)
class GetOwnGymUseCase(private val gyms: GymRepository) {
    fun get(): Gym {
        val caller = TenantContextHolder.get()
        val gymId = caller?.gymId?.takeIf { caller.role == Role.GYM_ADMIN } ?: throw GymException.NotAllowed()
        return gyms.findById(gymId) ?: throw GymException.NotFound()
    }
}
