package com.stratai.gym.saas.programs.application

import com.stratai.gym.saas.catalog.api.ExerciseLookup
import com.stratai.gym.saas.programs.api.ProgramSchedule
import com.stratai.gym.saas.programs.api.ScheduledDay
import com.stratai.gym.saas.programs.api.ScheduledExercise
import com.stratai.gym.saas.programs.api.ScheduledProgram
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** [ProgramSchedule] over the program tables: what a program schedules now, with the names of its exercises. */
@Service
@Transactional
class ProgramScheduleService(private val programs: ProgramRepository, private val catalog: ExerciseLookup) : ProgramSchedule {

    override fun find(programId: UUID): ScheduledProgram? {
        val program = programs.findById(programId) ?: return null
        val names = catalog.find(program.days.flatMap { day -> day.exercises.map { it.exerciseId } }.toSet())
        return ScheduledProgram(
            program.id,
            program.days.map { day ->
                ScheduledDay(day.id, day.weekday, day.label, day.exercises.map { ScheduledExercise(it.id, it.exerciseId, names[it.exerciseId]?.name, it.sets, it.reps) })
            },
        )
    }
}
