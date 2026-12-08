package com.stratai.gym.saas.feature.programs

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.DraftDay
import com.stratai.gym.saas.core.data.DraftError
import com.stratai.gym.saas.core.data.DraftExercise
import com.stratai.gym.saas.core.data.DraftField
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.feature.exercise.ExerciseThumbnail
import com.stratai.gym.saas.core.i18n.Weekdays
import java.util.Locale

/** Creates a program or edits one of the member's own, as opened with [ProgramBuilderViewModel.start]. Once it saved or was discarded it resets, which closes the route. */
@Composable
fun ProgramBuilderScreen(viewModel: ProgramBuilderViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(state.status) {
        if (state.status == BuilderStatus.CLOSED) viewModel.reset()
    }
    // Back and the back button both go through the guard, so unsaved changes are never dropped silently.
    BackHandler(onBack = viewModel::back)
    BackHandler(enabled = state.picker != null, onBack = viewModel::closePicker)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(
                stringResource(if (state.programId == null) R.string.builder_title_new else R.string.builder_title_edit),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = viewModel::back) { Text(stringResource(R.string.programs_back)) }
        }
        if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
        state.message?.let { message ->
            Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(message.text()), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.training_message_dismiss)) }
            }
        }
        when (state.status) {
            BuilderStatus.IDLE, BuilderStatus.LOADING, BuilderStatus.CLOSED -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            BuilderStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::retry) { Text(stringResource(R.string.retry)) }
            }
            BuilderStatus.EDITING -> Editor(state, viewModel, locale)
        }
    }
    state.picker?.let { PickerDialog(it, viewModel) }
    if (state.confirmDiscard) {
        AlertDialog(
            onDismissRequest = viewModel::keepEditing,
            title = { Text(stringResource(R.string.builder_discard_title)) },
            text = { Text(stringResource(R.string.builder_discard_body)) },
            confirmButton = { TextButton(onClick = viewModel::discard) { Text(stringResource(R.string.builder_discard)) } },
            dismissButton = { TextButton(onClick = viewModel::keepEditing) { Text(stringResource(R.string.builder_keep)) } },
        )
    }
}

private fun BuilderMessage.text(): Int = when (this) {
    BuilderMessage.SAVE_FAILED -> R.string.builder_message_save_failed
    BuilderMessage.TOO_MANY_PROGRAMS -> R.string.builder_message_too_many
    BuilderMessage.MAYBE_CREATED -> R.string.builder_message_maybe_created
    BuilderMessage.MEMBER_TOO_MANY_PROGRAMS -> R.string.builder_message_member_too_many
    BuilderMessage.MEMBER_MAYBE_CREATED -> R.string.builder_message_member_maybe_created
}

private fun DraftError.text(): Int = when (this) {
    DraftError.NAME_REQUIRED -> R.string.builder_error_name_required
    DraftError.NAME_TOO_LONG -> R.string.builder_error_name_too_long
    DraftError.DAYS_REQUIRED -> R.string.builder_error_days_required
    DraftError.LABEL_REQUIRED -> R.string.builder_error_label_required
    DraftError.LABEL_TOO_LONG -> R.string.builder_error_label_too_long
    DraftError.EXERCISES_REQUIRED -> R.string.builder_error_exercises_required
    DraftError.EXERCISES_TOO_MANY -> R.string.builder_error_exercises_too_many
    DraftError.SETS_INVALID -> R.string.builder_error_sets_invalid
    DraftError.REPS_INVALID -> R.string.builder_error_reps_invalid
}

@Composable
private fun ErrorText(error: DraftError?) {
    if (error != null) Text(stringResource(error.text()), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun Editor(state: BuilderState, viewModel: ProgramBuilderViewModel, locale: Locale) {
    val errors = state.errors
    OutlinedTextField(
        value = state.draft.name,
        onValueChange = viewModel::setName,
        label = { Text(stringResource(R.string.builder_name)) },
        isError = DraftField.Name in errors,
        supportingText = { ErrorText(errors[DraftField.Name]) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    state.draft.days.forEach { day -> DayCard(day, errors, viewModel, locale) }
    ErrorText(errors[DraftField.Days])
    AddDay(state.draft.unusedWeekdays(), locale, viewModel::addDay)
    Button(onClick = viewModel::save, enabled = !state.saving, modifier = Modifier.fillMaxWidth()) {
        if (state.saving) CircularProgressIndicator(Modifier.width(20.dp)) else Text(stringResource(R.string.builder_save))
    }
}

@Composable
private fun AddDay(unused: List<Int>, locale: Locale, onAdd: (Int) -> Unit) {
    if (unused.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.builder_add_day)) }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        unused.forEach { weekday ->
            DropdownMenuItem(text = { Text(Weekdays.name(weekday, locale)) }, onClick = {
                open = false
                onAdd(weekday)
            })
        }
    }
}

@Composable
private fun DayCard(day: DraftDay, errors: Map<DraftField, DraftError>, viewModel: ProgramBuilderViewModel, locale: Locale) {
    val weekday = Weekdays.name(day.weekday, locale)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(weekday, style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { viewModel.removeDay(day.weekday) }) { Text(stringResource(R.string.builder_remove_day, weekday)) }
            }
            OutlinedTextField(
                value = day.label,
                onValueChange = { viewModel.setLabel(day.weekday, it) },
                label = { Text(stringResource(R.string.builder_day_label)) },
                isError = DraftField.Label(day.weekday) in errors,
                supportingText = { ErrorText(errors[DraftField.Label(day.weekday)]) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            day.exercises.forEachIndexed { index, exercise ->
                ExerciseRow(day.weekday, exercise, index, day.exercises.lastIndex, errors, viewModel)
            }
            ErrorText(errors[DraftField.Exercises(day.weekday)])
            OutlinedButton(onClick = { viewModel.openPicker(day.weekday) }) { Text(stringResource(R.string.builder_add_exercise)) }
        }
    }
}

@Composable
private fun ExerciseRow(weekday: Int, exercise: DraftExercise, index: Int, last: Int, errors: Map<DraftField, DraftError>, viewModel: ProgramBuilderViewModel) {
    val name = exercise.name ?: stringResource(R.string.exercise_unavailable)
    val up = stringResource(R.string.builder_move_up, name)
    val down = stringResource(R.string.builder_move_down, name)
    val remove = stringResource(R.string.builder_remove_exercise, name)
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.Top) {
            NumberField(R.string.builder_sets, exercise.sets, errors[DraftField.Sets(exercise.key)], Modifier.weight(1f)) { viewModel.setSets(weekday, exercise.key, it) }
            NumberField(R.string.builder_reps, exercise.reps, errors[DraftField.Reps(exercise.key)], Modifier.weight(1f)) { viewModel.setReps(weekday, exercise.key, it) }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.End, Alignment.CenterVertically) {
            TextButton(onClick = { viewModel.moveExercise(weekday, exercise.key, -1) }, enabled = index > 0, modifier = Modifier.semantics { contentDescription = up }) { Text("\u25B2") }
            TextButton(onClick = { viewModel.moveExercise(weekday, exercise.key, 1) }, enabled = index < last, modifier = Modifier.semantics { contentDescription = down }) { Text("\u25BC") }
            TextButton(onClick = { viewModel.removeExercise(weekday, exercise.key) }, modifier = Modifier.semantics { contentDescription = remove }) {
                Text(stringResource(R.string.programs_delete))
            }
        }
    }
}

@Composable
private fun NumberField(label: Int, value: Int?, error: DraftError?, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value?.toString().orEmpty(),
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
        isError = error != null,
        supportingText = { ErrorText(error) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun PickerDialog(picker: ExercisePicker, viewModel: ProgramBuilderViewModel) {
    AlertDialog(
        onDismissRequest = viewModel::closePicker,
        title = {
            OutlinedTextField(
                value = picker.query,
                onValueChange = viewModel::search,
                label = { Text(stringResource(R.string.builder_search)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        text = {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                if (picker.loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                if (picker.failed) {
                    Text(stringResource(R.string.builder_search_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = viewModel::retrySearch) { Text(stringResource(R.string.retry)) }
                } else if (!picker.loading && picker.results.isEmpty()) {
                    Text(stringResource(R.string.builder_no_results))
                }
                // The previous results stay while the next ones load, so the list does not blink while typing.
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(picker.results, key = { it.id }) { exercise ->
                        TextButton(onClick = { viewModel.pick(exercise) }, modifier = Modifier.fillMaxWidth()) {
                            // Step 1 of the gallery, when the exercise has one; the name next to it already says what it is.
                            exercise.thumbnail?.let { ExerciseThumbnail(it, Modifier.size(40.dp).padding(end = 8.dp)) }
                            Text(exercise.name, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = viewModel::closePicker) { Text(stringResource(R.string.builder_close)) } },
    )
}
