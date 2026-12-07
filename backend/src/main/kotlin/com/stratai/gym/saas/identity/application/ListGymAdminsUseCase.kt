package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.api.AccessPolicy
import com.stratai.gym.saas.identity.api.AccessPrincipal
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.TenantContextHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The SUPERADMIN's view of the admins of a gym (account-provisioning: Who creates whom), so the platform can offer a
 * password reset for admins that already exist. The caller's role is decided before the gym is looked up, so a caller
 * that may never list learns nothing about which ids exist.
 */
@Service
@Transactional(readOnly = true)
class ListGymAdminsUseCase(
    private val users: AppUserRepository,
    private val gyms: GymBrandingReader,
) {
    fun list(gymId: GymId): List<AppUser> {
        val caller = TenantContextHolder.require()
        if (!AccessPolicy.canListGymAdmins(AccessPrincipal(caller.userId ?: throw ProvisioningException.NotAllowed(), caller.gymId, caller.role))) {
            throw ProvisioningException.NotAllowed()
        }
        gyms.findById(gymId) ?: throw ProvisioningException.GymNotFound()
        return users.findGymAdmins(gymId)
    }
}
