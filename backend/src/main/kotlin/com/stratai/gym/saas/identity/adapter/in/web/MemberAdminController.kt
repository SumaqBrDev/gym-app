package com.stratai.gym.saas.identity.adapter.`in`.web

import com.fasterxml.jackson.annotation.JsonAnySetter
import com.fasterxml.jackson.annotation.JsonIgnore
import com.stratai.gym.saas.identity.application.ManageMembersUseCase
import com.stratai.gym.saas.identity.application.ManageUserException
import com.stratai.gym.saas.shared.UserId
import java.time.LocalDate
import java.util.UUID
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** A request body that remembers the properties it does not declare, so they are refused instead of silently ignored. */
abstract class StrictRequest {
    @JsonIgnore
    private var unknownProperties = 0

    @JsonAnySetter
    @Suppress("UNUSED_PARAMETER")
    private fun unknown(name: String, value: Any?) {
        unknownProperties++
    }

    fun hasUnknownProperties() = unknownProperties > 0
}

/** Body of `PUT /members/{id}/trainer`; mirrors `AssignTrainerRequest`. The property is required, `null` clears the assignment. */
class AssignTrainerRequest : StrictRequest() {
    var trainerId: UUID? = null
        set(value) {
            field = value
            trainerGiven = true
        }

    /** Whether the body carried `trainerId` at all: absent is a mistake, `null` is the request to unassign. */
    @get:JsonIgnore
    var trainerGiven = false
        private set
}

/** Body of `PUT /members/{id}/membership`; mirrors `SetMembershipRequest`. */
class SetMembershipRequest : StrictRequest() {
    var validUntil: LocalDate? = null
}

/**
 * A gym admin's assignment of members to trainers and the membership end of members (account-provisioning: Member
 * assignment and validity). The gym always comes from the caller's tenant context, never from the request.
 */
@RestController
class MemberAdminController(private val members: ManageMembersUseCase) {

    @PutMapping("/members/{id}/trainer")
    fun assignTrainer(@PathVariable id: UUID, @RequestBody request: AssignTrainerRequest): ManagedUserDetailResponse {
        if (request.hasUnknownProperties() || !request.trainerGiven) throw ManageUserException.Invalid("The body must be exactly {\"trainerId\": <uuid or null>}")
        return members.assignTrainer(UserId(id), request.trainerId?.let(::UserId)).toDetailResponse()
    }

    @PutMapping("/members/{id}/membership")
    fun setMembership(@PathVariable id: UUID, @RequestBody request: SetMembershipRequest): ManagedUserDetailResponse {
        if (request.hasUnknownProperties()) throw ManageUserException.Invalid("The body must be exactly {\"validUntil\": <date>}")
        return members.setMembership(UserId(id), request.validUntil).toDetailResponse()
    }
}
