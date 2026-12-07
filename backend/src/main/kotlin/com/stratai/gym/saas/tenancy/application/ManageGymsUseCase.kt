package com.stratai.gym.saas.tenancy.application

import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.GymStatusChanged
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymCode
import com.stratai.gym.saas.tenancy.domain.GymFields
import com.stratai.gym.saas.tenancy.domain.GymStatus
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Raw input of a new gym; validated by [ManageGymsUseCase.create]. */
data class CreateGymCommand(val code: String, val name: String, val language: String, val timezone: String, val validUntil: LocalDate)

/** Fields to change; a null field stays as it is. The code is not editable. */
data class UpdateGymCommand(
    val name: String? = null,
    val language: String? = null,
    val timezone: String? = null,
    val validUntil: LocalDate? = null,
    val logoMediaId: UUID? = null,
)

/**
 * The superadmin's gym management (tenant-management: Gym creation, Gym update, activation and validity).
 *
 * The superadmin is a privileged role for row level security, so the request's own transaction already spans
 * tenants. Every operation decides on the caller's role BEFORE looking anything up, so a caller that may never manage
 * gyms learns nothing about which ids exist.
 *
 * Status, validity and timezone decide whether a gym's users are blocked, so every change of them publishes
 * [GymStatusChanged]; the principal cache drops that gym's users once this transaction commits.
 */
@Service
@Transactional
class ManageGymsUseCase(
    private val gyms: GymRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
    private val media: MediaReader,
) {
    fun create(command: CreateGymCommand): Gym {
        requireSuperadmin()
        val gym = validated {
            val timezone = GymFields.timezone(command.timezone)
            val validUntil = command.validUntil
            require(!validUntil.isBefore(LocalDate.now(clock.withZone(ZoneId.of(timezone))))) { "Valid until cannot be in the past" }
            Gym(
                id = GymId(UUID.randomUUID()),
                code = GymCode.of(command.code),
                name = GymFields.name(command.name),
                language = GymFields.language(command.language),
                timezone = timezone,
                status = GymStatus.ACTIVE,
                validUntil = validUntil,
                logoMediaId = null,
            )
        }
        try {
            gyms.insert(gym)
        } catch (e: DuplicateGymCodeException) {
            throw GymException.CodeTaken()
        }
        return gym
    }

    @Transactional(readOnly = true)
    fun list(): List<Gym> {
        requireSuperadmin()
        return gyms.findAll()
    }

    @Transactional(readOnly = true)
    fun get(id: GymId): Gym {
        requireSuperadmin()
        return gyms.findById(id) ?: throw GymException.NotFound()
    }

    fun update(id: GymId, command: UpdateGymCommand): Gym {
        requireSuperadmin()
        val current = gyms.findByIdForUpdate(id) ?: throw GymException.NotFound()
        val updated = validated {
            current.copy(
                name = command.name?.let(GymFields::name) ?: current.name,
                language = command.language?.let(GymFields::language) ?: current.language,
                timezone = command.timezone?.let(GymFields::timezone) ?: current.timezone,
                validUntil = command.validUntil ?: current.validUntil,
                logoMediaId = command.logoMediaId ?: current.logoMediaId,
            )
        }
        command.logoMediaId?.let { media.requireLogoOf(id, it) }
        gyms.update(updated)
        if (command.timezone != null || command.validUntil != null) events.publishEvent(GymStatusChanged(id))
        return updated
    }

    fun activate(id: GymId): Gym = changeStatus(id, GymStatus.ACTIVE)

    fun deactivate(id: GymId): Gym = changeStatus(id, GymStatus.INACTIVE)

    /** Idempotent, and announced even when nothing changed so a lost earlier announcement is repaired. */
    private fun changeStatus(id: GymId, status: GymStatus): Gym {
        requireSuperadmin()
        val updated = (gyms.findByIdForUpdate(id) ?: throw GymException.NotFound()).copy(status = status)
        gyms.update(updated)
        events.publishEvent(GymStatusChanged(id))
        return updated
    }

    private fun requireSuperadmin() {
        if (TenantContextHolder.get()?.role != Role.SUPERADMIN) throw GymException.NotAllowed()
    }

    private inline fun <T> validated(block: () -> T): T =
        try {
            block()
        } catch (e: IllegalArgumentException) {
            throw GymException.Invalid(e.message.orEmpty())
        }
}
