package com.stratai.gym.saas.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.data.WorkoutExercise
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.i18n.Weekdays

/** Today's workout. It reloads every time it enters the screen, so a log made in another tab shows up here. */
@Composable
fun HomeScreen(onOpenTraining: () -> Unit, viewModel: HomeViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refresh() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
        when (state.status) {
            HomeStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            HomeStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
            }
            HomeStatus.NO_PROGRAM -> Text(stringResource(R.string.home_no_program))
            HomeStatus.REST_DAY -> Text(stringResource(R.string.home_rest_day))
            HomeStatus.SCHEDULED -> state.today?.let { DaySection(stringResource(R.string.home_title), it) }
        }
        state.makeUp?.let { MakeUpBanner(it) }
        val hasWork = state.status == HomeStatus.SCHEDULED || state.makeUp != null
        if (hasWork) Button(onClick = onOpenTraining, enabled = !state.readOnly, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.home_open_training))
        }
    }
}

@Composable
private fun MakeUpBanner(day: WorkoutDay) {
    val weekday = Weekdays.name(day.scheduledDate, LocalConfiguration.current.locales[0])
    Notice(stringResource(R.string.home_makeup_title), stringResource(R.string.home_makeup_body, weekday))
    day.exercises.forEach { ExerciseRow(it) }
}

@Composable
private fun DaySection(title: String, day: WorkoutDay) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(day.label, style = MaterialTheme.typography.titleMedium)
    day.exercises.forEach { ExerciseRow(it) }
}

@Composable
private fun ExerciseRow(exercise: WorkoutExercise) {
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(exercise.name ?: stringResource(R.string.exercise_unavailable), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.exercise_sets_reps, exercise.sets, exercise.reps), style = MaterialTheme.typography.bodySmall)
        }
        Text(stringResource(if (exercise.completed) R.string.exercise_done else R.string.exercise_pending))
    }
}
