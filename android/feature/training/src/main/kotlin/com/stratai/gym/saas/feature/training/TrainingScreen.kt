package com.stratai.gym.saas.feature.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.i18n.Weekdays
import com.stratai.gym.saas.feature.exercise.WithExerciseDetail
import com.stratai.gym.saas.feature.exercise.ExerciseDetailViewModel
import com.stratai.gym.saas.feature.exercise.ExerciseDetailsButton
import java.util.Locale

/** The active program and the days the member can log. It reloads whenever it enters the screen. */
@Composable
fun TrainingScreen(onOpenPrograms: () -> Unit = {}, viewModel: TrainingViewModel = viewModel(), exercise: ExerciseDetailViewModel = viewModel()) {
    // The exercise detail is drawn over the screen, which stays composed underneath (scroll position and all).
    WithExerciseDetail(exercise) { TrainingContent(onOpenPrograms, viewModel, exercise) }
}

@Composable
private fun TrainingContent(onOpenPrograms: () -> Unit, viewModel: TrainingViewModel, exercise: ExerciseDetailViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(Unit) { viewModel.onScreenShown() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onOpenPrograms, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.programs_title)) }
        if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
        state.message?.let { message ->
            Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(message.text()), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.training_message_dismiss)) }
            }
        }
        when (state.status) {
            TrainingStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            TrainingStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
            }
            TrainingStatus.NO_PROGRAM -> Text(stringResource(R.string.home_no_program))
            TrainingStatus.READY -> {
                state.makeUp?.let { DayLog(stringResource(R.string.training_makeup_title, Weekdays.name(it.scheduledDate, locale)), it, viewModel, exercise) }
                state.today?.let { DayLog(stringResource(R.string.training_log_title), it, viewModel, exercise) }
                state.program?.let { ProgramView(it, locale, exercise) }
            }
        }
    }
}

private fun TrainingMessage.text(): Int = when (this) {
    TrainingMessage.LOG_FAILED -> R.string.training_message_log_failed
    TrainingMessage.DATE_NOT_ALLOWED -> R.string.training_message_date_not_allowed
}

@Composable
private fun DayLog(title: String, day: WorkoutDay, viewModel: TrainingViewModel, details: ExerciseDetailViewModel) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(day.label, style = MaterialTheme.typography.titleMedium)
    day.exercises.forEach { exercise ->
        val name = exercise.name ?: stringResource(R.string.exercise_unavailable)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).toggleable(exercise.completed, true, Role.Checkbox) { viewModel.toggleExercise(day.scheduledDate, exercise.id) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = exercise.completed, onCheckedChange = null)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(name, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.exercise_sets_reps, exercise.sets, exercise.reps), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (exercise.exerciseId.isNotEmpty()) ExerciseDetailsButton(name, onClick = { details.open(exercise.exerciseId, name) })
        }
    }
    Row(
        Modifier.fillMaxWidth().toggleable(day.attended, true, Role.Checkbox) { viewModel.toggleAttendance(day.scheduledDate) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = day.attended, onCheckedChange = null)
        Text(stringResource(R.string.training_attendance), Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun ProgramView(program: Program, locale: Locale, details: ExerciseDetailViewModel) {
    Text(stringResource(R.string.training_program_title, program.name), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.training_days_per_week, program.daysPerWeek), style = MaterialTheme.typography.bodyMedium)
    program.days.forEach { day ->
        Text("${Weekdays.name(day.weekday, locale)} - ${day.label}", style = MaterialTheme.typography.titleMedium)
        day.exercises.forEach { exercise ->
            val name = exercise.name ?: stringResource(R.string.exercise_unavailable)
            val suffix = if (exercise.removed) " (${stringResource(R.string.training_exercise_retired)})" else ""
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("$name$suffix: ${stringResource(R.string.exercise_sets_reps, exercise.sets, exercise.reps)}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                if (exercise.exerciseId.isNotEmpty()) ExerciseDetailsButton(name, onClick = { details.open(exercise.exerciseId, name) })
            }
        }
    }
}
