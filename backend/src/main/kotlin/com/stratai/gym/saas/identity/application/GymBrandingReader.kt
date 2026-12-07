package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.shared.GymId
import java.util.UUID

/** What a client needs to brand its screens, pick its language and show times for one gym. */
data class GymBranding(
    val code: String,
    val name: String,
    val logoMediaId: UUID?,
    val language: String,
    val timezone: String,
    /** A short-lived signed URL of the logo; null when the gym has none or it is not available. */
    val logoUrl: String? = null,
)

/** Outbound port reading a gym's branding. Implementations run inside the caller's transaction. */
interface GymBrandingReader {
    /** The branding of [gymId], or null when the gym is not visible to the current database role. */
    fun findById(gymId: GymId): GymBranding?
}
