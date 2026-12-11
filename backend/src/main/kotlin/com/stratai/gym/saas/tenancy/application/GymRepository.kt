package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.tenancy.domain.Gym
import java.util.UUID

/** The code is already used by another gym (codes are unique in any casing). */
class DuplicateGymCodeException : RuntimeException("Gym code already taken")

/** Outbound port to the `gym` table. Every method joins the caller's transaction. */
interface GymRepository {
    /** Stores a new gym; throws [DuplicateGymCodeException] when its code is taken. */
    fun insert(gym: Gym)

    fun findAll(): List<Gym>

    /** The gym locked for the rest of the transaction, so concurrent edits apply one after the other. */
    fun findByIdForUpdate(id: GymId): Gym?

    fun findById(id: GymId): Gym?

    /** Writes every editable field of [gym]; the code never changes. Platform use only. */
    fun update(gym: Gym)

    /** Writes only the name, language, logo and self-registration flag of the gym and bumps its version: all a gym's own admin may change. */
    fun updateBranding(id: GymId, name: String, language: String, logoMediaId: UUID?, memberSelfRegistration: Boolean)
}
