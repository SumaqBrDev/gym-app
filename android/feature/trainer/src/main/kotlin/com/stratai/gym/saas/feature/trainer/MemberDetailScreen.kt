package com.stratai.gym.saas.feature.trainer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.ProgressState
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.i18n.Weekdays
import com.stratai.gym.saas.feature.exercise.ExerciseDetailsButton
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** One member as the trainer sees them: progress, today's workout (read-only) and programs. It reloads whenever it enters the screen. */
@Composable
fun MemberDetailScreen(
    state: TrainerMemberState,
    viewModel: TrainerMemberViewModel,
    onAssign: () -> Unit,
    onEdit: (String) -> Unit,
    onOpenExercise: (exerciseId: String, name: String) -> Unit = { _, _ -> },
) {
    val member = state.member ?: return
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(member.memberId) { viewModel.onScreenShown() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(member.displayName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = viewModel::close) { Text(stringResource(R.string.trainer_detail_back)) }
        }
        state.message?.let {
            Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(R.string.trainer_message_delete_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.training_message_dismiss)) }
            }
        }
        Text(stringResource(R.string.trainer_section_progress), style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProgressPeriod.entries.forEach { period ->
                val label = if (period == ProgressPeriod.WEEK) R.string.progress_period_week else R.string.progress_period_month
                FilterChip(selected = state.period == period, onClick = { viewModel.selectPeriod(period) }, label = { Text(stringResource(label)) })
            }
        }
        Loaded(state.progress, { viewModel.retry(Section.PROGRESS) }) { ProgressSummary(it, locale) }
        Text(stringResource(R.string.trainer_section_today), style = MaterialTheme.typography.titleMedium)
        Loaded(state.today, { viewModel.retry(Section.TODAY) }) { TodaySummary(it, onOpenExercise) }
        Text(stringResource(R.string.trainer_section_programs), style = MaterialTheme.typography.titleMedium)
        Loaded(state.programs, { viewModel.retry(Section.PROGRAMS) }) { list -> Programs(list, locale, viewModel, onAssign, onEdit) }
    }
    state.confirmDelete?.let { program ->
        AlertDialog(
            onDismissRequest = viewModel::cancelDelete,
            title = { Text(stringResource(R.string.programs_delete_title)) },
            text = { Text(stringResource(R.string.trainer_delete_body, program.name)) },
            confirmButton = { TextButton(onClick = viewModel::confirmDelete) { Text(stringResource(R.string.programs_confirm)) } },
            dismissButton = { TextButton(onClick = viewModel::cancelDelete) { Text(stringResource(R.string.programs_cancel)) } },
        )
    }
}

@Composable
private fun <T> Loaded(load: Load<T>, onRetry: () -> Unit, content: @Composable (T) -> Unit) {
    when (load) {
        Load.Loading -> CircularProgressIndicator(Modifier.padding(8.dp))
        Load.Failed -> {
            Text(stringResource(R.string.trainer_section_failed), color = MaterialTheme.colorScheme.error)
            Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        is Load.Ready -> content(load.value)
    }
}

@Composable
private fun ProgressSummary(progress: Progress, locale: Locale) {
    when (progress.state) {
        ProgressState.NO_PROGRAM -> Text(stringResource(R.string.trainer_progress_no_program))
        ProgressState.NO_PLAN -> Text(stringResource(R.string.trainer_progress_no_plan))
        ProgressState.OK -> {
            val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
            val percent = progress.percent ?: 0
            val headline = stringResource(R.string.trainer_progress_percent, percent)
            Text(stringResource(R.string.progress_range, format.format(progress.from), format.format(progress.to)), style = MaterialTheme.typography.bodyMedium)
            Text(headline, style = MaterialTheme.typography.headlineMedium)
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth().semantics { contentDescription = headline })
            Text(stringResource(R.string.progress_exercises, progress.executed, progress.planned))
            Text(stringResource(R.string.progress_days, progress.attendedDays, progress.plannedDays))
        }
    }
}

@Composable
private fun TodaySummary(today: Today, onOpenExercise: (String, String) -> Unit) {
    when (today.state) {
        DayState.NO_PROGRAM -> Text(stringResource(R.string.trainer_today_no_program))
        DayState.REST_DAY -> Text(stringResource(R.string.trainer_today_rest))
        DayState.SCHEDULED -> today.today?.let { Workout(it, null, onOpenExercise) }
    }
    today.makeUp?.let { Workout(it, stringResource(R.string.trainer_today_makeup, it.label), onOpenExercise) }
}

/** A planned day, read-only: the trainer sees what is done, never changes it. */
@Composable
private fun Workout(day: WorkoutDay, title: String?, onOpenExercise: (String, String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(title ?: day.label, style = MaterialTheme.typography.titleSmall)
            Text(stringResource(if (day.attended) R.string.trainer_today_attended else R.string.trainer_today_not_attended), style = MaterialTheme.typography.labelLarge)
            day.exercises.forEach { exercise ->
                val name = exercise.name ?: stringResource(R.string.exercise_unavailable)
                val status = stringResource(if (exercise.completed) R.string.trainer_exercise_done else R.string.trainer_exercise_pending)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("${stringResource(R.string.trainer_exercise_line, name, exercise.sets, exercise.reps)} ($status)", modifier = Modifier.weight(1f))
                    if (exercise.exerciseId.isNotEmpty()) ExerciseDetailsButton(name, onClick = { onOpenExercise(exercise.exerciseId, name) })
                }
            }
        }
    }
}

@Composable
private fun Programs(list: List<Program>, locale: Locale, viewModel: TrainerMemberViewModel, onAssign: () -> Unit, onEdit: (String) -> Unit) {
    Text(stringResource(R.string.trainer_programs_note), style = MaterialTheme.typography.bodySmall)
    Button(onClick = onAssign, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.trainer_programs_assign)) }
    if (list.isEmpty()) Text(stringResource(R.string.trainer_programs_empty))
    list.forEach { program ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                Text(program.name, style = MaterialTheme.typography.titleMedium)
                val origin = if (program.source == ProgramSource.SELF) R.string.programs_badge_self else R.string.programs_badge_trainer
                val badges = listOfNotNull(stringResource(origin), if (program.active) stringResource(R.string.programs_badge_active) else null)
                Text(badges.joinToString(" - "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(program.days.sortedBy { it.weekday }.joinToString(", ") { Weekdays.name(it.weekday, locale) }, style = MaterialTheme.typography.bodyMedium)
                // Only the programs trainers made can be changed here; the member's own are read-only.
                if (program.source == ProgramSource.TRAINER) {
                    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onEdit(program.id) }) { Text(stringResource(R.string.programs_edit)) }
                        TextButton(onClick = { viewModel.askDelete(program.id) }) { Text(stringResource(R.string.programs_delete)) }
                    }
                }
            }
        }
    }
}
