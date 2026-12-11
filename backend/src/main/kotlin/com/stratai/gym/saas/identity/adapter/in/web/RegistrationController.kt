package com.stratai.gym.saas.identity.adapter.`in`.web

import com.stratai.gym.saas.identity.application.RegisterMemberCommand
import com.stratai.gym.saas.identity.application.RegisterMemberUseCase
import com.stratai.gym.saas.identity.application.RegistrationResult
import com.stratai.gym.saas.identity.domain.AppUser
import com.stratai.gym.saas.identity.domain.UserStatus
import java.util.UUID
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController

/**
 * Body of `POST /registrations`; mirrors the `RegistrationRequest` schema. There is no role: only a MEMBER can
 * self-register, and an unknown field such as `role` is ignored. The password may be left out only to replay a
 * registration that already settled.
 */
data class RegistrationRequest(
    val gymCode: String,
    val username: String,
    val displayName: String,
    val password: String? = null,
) {
    /** A data class would print the password; a request may end up in a log line. */
    override fun toString() = "RegistrationRequest(gymCode=$gymCode, username=$username)"
}

/** Response of `POST /registrations`; mirrors the `Registration` schema. It never carries the password. */
data class RegistrationResponse(val userId: UUID, val status: UserStatus)

/**
 * The public self-registration endpoint (member-self-registration). It has no caller: it runs in its own security
 * chain that ignores any bearer token, so it never resolves a tenant. The gym comes from the code in the body and is
 * resolved, bound and checked by [RegisterMemberUseCase], which also validates the input before any lookup so an
 * invalid request gets the same answer whatever the gym is. Every response is `no-store`.
 */
@RestController
class RegistrationController(private val registerMember: RegisterMemberUseCase) {

    /** 201 for a new registration, 200 when the idempotency key was already used by an equal request. */
    // produces: an Accept the endpoint cannot satisfy is refused before the registration runs, not after it has been done.
    @PostMapping("/registrations", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun register(
        @RequestHeader("Idempotency-Key") idempotencyKey: String,
        @RequestBody request: RegistrationRequest,
    ): ResponseEntity<RegistrationResponse> {
        val command = RegisterMemberCommand(request.gymCode, request.username, request.displayName, request.password, idempotencyKey)
        return when (val result = registerMember.register(command)) {
            is RegistrationResult.Registered -> noStore(HttpStatus.CREATED, result.user.toResponse())
            is RegistrationResult.Replayed -> noStore(HttpStatus.OK, result.user.toResponse())
        }
    }

    private fun noStore(status: HttpStatus, body: RegistrationResponse): ResponseEntity<RegistrationResponse> =
        ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body)

    private fun AppUser.toResponse() = RegistrationResponse(id.value, status)
}
