package com.stratai.gym.saas.identity.application

import com.stratai.gym.saas.shared.GymId
import java.time.LocalDate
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

/**
 * What a public registration needs to know about the gym a code points at. The reader reports the raw facts; the use
 * case decides whether the gym accepts registrations, so every refusal cause takes the same path.
 */
data class RegistrationTarget(
    val gymId: GymId,
    val code: String,
    val timezone: String,
    val active: Boolean,
    val validUntil: LocalDate,
    /** The gym admin's opt-in to member self-registration. */
    val selfRegistrationEnabled: Boolean,
)

/** Outbound port reading a gym's branding. Implementations run inside the caller's transaction. */
interface GymBrandingReader {
    /** The branding of [gymId], or null when the gym is not visible to the current database role. */
    fun findById(gymId: GymId): GymBranding?

    /** The registration facts of the gym with exactly this [code], or null when there is none. Callers run as `SYSTEM`: the caller has no tenant yet. */
    fun findRegistrationTarget(code: String): RegistrationTarget?
}
