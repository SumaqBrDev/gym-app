package com.stratai.gym.saas.training.adapter.`in`.web

import com.stratai.gym.saas.shared.UserId
import com.stratai.gym.saas.training.application.LogWorkoutUseCase
import com.stratai.gym.saas.training.application.ViewTodayWorkoutUseCase
import java.time.LocalDate
import java.util.UUID
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * What a member did with their program (workout-tracking). The member comes from the path, the gym from the caller's
 * tenant; who may read or write is decided by the use cases. The logging endpoints take no body: the only thing the client
 * names is the scheduled date, in the path, and the date the work was performed on is the server's.
 */
@RestController
class WorkoutController(private val log: LogWorkoutUseCase, private val today: ViewTodayWorkoutUseCase) {

    @GetMapping("/members/{id}/today")
    fun today(@PathVariable id: UUID): TodayWorkoutResponse = today.view(UserId(id)).toResponse()

    @PutMapping("/members/{id}/workouts/{scheduledDate}/exercises/{programExerciseId}")
    fun logExercise(@PathVariable id: UUID, @PathVariable scheduledDate: LocalDate, @PathVariable programExerciseId: UUID): LoggedExerciseResponse =
        log.log(UserId(id), scheduledDate, programExerciseId).toResponse()

    @DeleteMapping("/members/{id}/workouts/{scheduledDate}/exercises/{programExerciseId}")
    fun unlogExercise(@PathVariable id: UUID, @PathVariable scheduledDate: LocalDate, @PathVariable programExerciseId: UUID): ResponseEntity<Void> {
        log.unlog(UserId(id), scheduledDate, programExerciseId)
        return ResponseEntity.noContent().build()
    }

    @PutMapping("/members/{id}/workouts/{scheduledDate}/attendance")
    fun setAttendance(@PathVariable id: UUID, @PathVariable scheduledDate: LocalDate, @RequestBody request: AttendanceRequest): AttendanceResponse {
        val attended = request.attended
        if (request.hasUnknownProperties() || attended == null) throw WorkoutRequestInvalid()
        return AttendanceResponse(scheduledDate, log.setAttendance(UserId(id), scheduledDate, attended))
    }
}

/** The attendance body is not exactly `{attended}`. */
class WorkoutRequestInvalid(message: String = "The body must be exactly {attended}") : RuntimeException(message)
