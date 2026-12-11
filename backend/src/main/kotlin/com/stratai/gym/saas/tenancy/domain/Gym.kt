package com.stratai.gym.saas.tenancy.domain

import com.stratai.gym.saas.shared.GymId
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Whether a gym's users may use the platform; deactivating never deletes data. */
enum class GymStatus { ACTIVE, INACTIVE }

/** A gym (tenant) as the superadmin manages it. [code] never changes after creation. */
data class Gym(
    val id: GymId,
    val code: GymCode,
    val name: String,
    val language: String,
    val timezone: String,
    val status: GymStatus,
    val validUntil: LocalDate,
    val logoMediaId: UUID?,
    /** Whether people may ask to join as members with the gym code; off until the gym's own admin turns it on. */
    val memberSelfRegistration: Boolean = false,
)

/** Validation of the editable gym fields; each function returns the normalized value or throws [IllegalArgumentException]. */
object GymFields {
    private const val MAX_NAME_LENGTH = 100
    private val LANGUAGES = setOf("es", "en", "pt-BR")
    private val ZONES: Set<String> = ZoneId.getAvailableZoneIds()

    fun name(raw: String): String {
        val name = raw.trim()
        require(name.isNotEmpty() && name.length <= MAX_NAME_LENGTH) { "Name must be 1 to $MAX_NAME_LENGTH characters" }
        return name
    }

    fun language(raw: String): String {
        require(raw in LANGUAGES) { "Language must be one of ${LANGUAGES.joinToString()}" }
        return raw
    }

    /** IANA region identifiers only; fixed offsets such as `+02:00` do not follow daylight saving. */
    fun timezone(raw: String): String {
        require(raw in ZONES) { "Timezone must be an IANA identifier such as America/Lima" }
        return raw
    }
}
