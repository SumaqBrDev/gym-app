package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.identity.domain.AppUser

/** Outbound port for local users. Implementations run inside the caller's transaction. */
interface AppUserRepository {
    /**
     * Resolves the user mapped to a verified Clerk `sub`. Row level security applies, so callers
     * resolving an identity before the tenant is known must run as the `SYSTEM` role.
     */
    fun findByClerkUserId(clerkUserId: String): AppUser?
}
