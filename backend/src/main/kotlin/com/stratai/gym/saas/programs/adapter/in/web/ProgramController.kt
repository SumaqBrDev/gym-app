package com.stratai.gym.saas.programs.adapter.`in`.web

import com.stratai.gym.saas.programs.application.ChooseActiveProgramUseCase
import com.stratai.gym.saas.programs.application.ManageProgramsUseCase
import com.stratai.gym.saas.programs.application.ProgramException
import com.stratai.gym.saas.shared.UserId
import java.util.UUID
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * The programs of a member (training-programs). The member comes from the path, the gym from the caller's tenant; who may
 * read or write is decided by the use case.
 */
@RestController
class ProgramController(private val programs: ManageProgramsUseCase, private val activeProgram: ChooseActiveProgramUseCase) {

    @GetMapping("/members/{id}/programs")
    fun list(@PathVariable id: UUID): ProgramListResponse = ProgramListResponse(programs.list(UserId(id)).map { it.toResponse() })

    @GetMapping("/members/{id}/programs/{programId}")
    fun get(@PathVariable id: UUID, @PathVariable programId: UUID): ProgramResponse = programs.get(UserId(id), programId).toResponse()

    @PostMapping("/members/{id}/programs")
    fun create(@PathVariable id: UUID, @RequestBody request: ProgramRequest): ResponseEntity<ProgramResponse> =
        ResponseEntity.status(HttpStatus.CREATED).body(programs.create(UserId(id), request.toDraft()).toResponse())

    @PutMapping("/members/{id}/programs/{programId}")
    fun replace(@PathVariable id: UUID, @PathVariable programId: UUID, @RequestBody request: ProgramRequest): ProgramResponse =
        programs.update(UserId(id), programId, request.toDraft()).toResponse()

    @PutMapping("/members/{id}/active-program")
    fun chooseActive(@PathVariable id: UUID, @RequestBody request: ActiveProgramRequest): ActiveProgramResponse {
        if (request.hasUnknownProperties()) throw ProgramException.Invalid("The body must be exactly {programId}")
        val chosen = activeProgram.choose(UserId(id), request.programId)
        return ActiveProgramResponse(chosen.programId, chosen.since)
    }

    @DeleteMapping("/members/{id}/programs/{programId}")
    fun delete(@PathVariable id: UUID, @PathVariable programId: UUID): ResponseEntity<Void> {
        programs.delete(UserId(id), programId)
        return ResponseEntity.noContent().build()
    }
}
