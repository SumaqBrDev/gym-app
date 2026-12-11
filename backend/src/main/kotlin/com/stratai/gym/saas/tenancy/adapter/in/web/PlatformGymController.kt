package com.stratai.gym.saas.tenancy.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.tenancy.application.CreateGymCommand
import com.stratai.gym.saas.tenancy.application.GymException
import com.stratai.gym.saas.tenancy.application.ManageGymsUseCase
import com.stratai.gym.saas.tenancy.application.UpdateGymCommand
import com.stratai.gym.saas.tenancy.domain.Gym
import com.stratai.gym.saas.tenancy.domain.GymStatus
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** Body of `POST /platform/gyms`; mirrors the `CreateGymRequest` schema of the OpenAPI contract. */
data class CreateGymRequest(val code: String, val name: String, val language: String, val timezone: String, val validUntil: LocalDate)

/**
 * Body of `PATCH /platform/gyms/{id}`; mirrors `UpdateGymRequest`. A null property is the same as an absent one.
 * The code and the status are not fields: the code never changes and the status moves through `:activate` and
 * `:deactivate`. Any property that is not a field is remembered so the controller can refuse the request instead of
 * silently ignoring something the caller believes was applied.
 */
data class UpdateGymRequest(
    val name: String? = null,
    val language: String? = null,
    val timezone: String? = null,
    val validUntil: LocalDate? = null,
    val logoMediaId: UUID? = null,
) {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/** A gym as the superadmin sees it; mirrors the `Gym` schema. */
data class GymResponse(
    val id: UUID,
    val code: String,
    val name: String,
    val language: String,
    val timezone: String,
    val status: GymStatus,
    val validUntil: LocalDate,
    val logoMediaId: UUID?,
    val memberSelfRegistration: Boolean,
)

/** Response of `GET /platform/gyms`; mirrors `GymList`. */
data class GymListResponse(val items: List<GymResponse>)

/**
 * Gym management of the platform (tenant-management). Only the SUPERADMIN reaches it: the security chain refuses
 * every other caller of the platform paths before a handler or a body is looked at.
 */
@RestController
class PlatformGymController(private val gyms: ManageGymsUseCase) {

    @PostMapping("/platform/gyms")
    fun create(@RequestBody request: CreateGymRequest): ResponseEntity<GymResponse> {
        val gym = gyms.create(CreateGymCommand(request.code, request.name, request.language, request.timezone, request.validUntil))
        return ResponseEntity.status(HttpStatus.CREATED).body(gym.toResponse())
    }

    @GetMapping("/platform/gyms")
    fun list() = GymListResponse(gyms.list().map { it.toResponse() })

    @GetMapping("/platform/gyms/{id}")
    fun get(@PathVariable id: UUID) = gyms.get(GymId(id)).toResponse()

    @PatchMapping("/platform/gyms/{id}")
    fun update(@PathVariable id: UUID, @RequestBody request: UpdateGymRequest): GymResponse {
        if (request.hasUnknownProperties()) throw GymException.Invalid("Only name, language, timezone, validUntil and logoMediaId can be updated")
        return gyms.update(GymId(id), UpdateGymCommand(request.name, request.language, request.timezone, request.validUntil, request.logoMediaId)).toResponse()
    }

    @PostMapping("/platform/gyms/{id}:activate")
    fun activate(@PathVariable id: UUID) = gyms.activate(GymId(id)).toResponse()

    @PostMapping("/platform/gyms/{id}:deactivate")
    fun deactivate(@PathVariable id: UUID) = gyms.deactivate(GymId(id)).toResponse()

    private fun Gym.toResponse() = GymResponse(id.value, code.value, name, language, timezone, status, validUntil, logoMediaId, memberSelfRegistration)
}
