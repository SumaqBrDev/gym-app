package com.stratai.gym.saas.feature.programs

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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import com.stratai.gym.saas.core.i18n.Weekdays
import java.util.Locale

/** The programs of the member. It reloads whenever it enters the screen. */
@Composable
fun MyProgramsScreen(onBack: () -> Unit, onCreate: () -> Unit, onEdit: (String) -> Unit, viewModel: MyProgramsViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(Unit) { viewModel.onScreenShown() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(stringResource(R.string.programs_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text(stringResource(R.string.programs_back)) }
        }
        if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
        state.message?.let {
            Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(stringResource(R.string.programs_message_change_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                TextButton(onClick = viewModel::dismissMessage) { Text(stringResource(R.string.training_message_dismiss)) }
            }
        }
        when (state.status) {
            ProgramsStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            ProgramsStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
            }
            ProgramsStatus.READY -> {
                Button(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.programs_new)) }
                if (state.programs.isEmpty()) Text(stringResource(R.string.programs_empty))
                state.programs.forEach { program -> ProgramCard(program, locale, viewModel, onEdit) }
            }
        }
    }
    state.confirm?.let { ConfirmDialog(it, viewModel) }
}

@Composable
private fun ProgramCard(program: Program, locale: Locale, viewModel: MyProgramsViewModel, onEdit: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
            Text(program.name, style = MaterialTheme.typography.titleMedium)
            val origin = if (program.source == ProgramSource.SELF) R.string.programs_badge_self else R.string.programs_badge_trainer
            val badges = listOfNotNull(stringResource(origin), if (program.active) stringResource(R.string.programs_badge_active) else null)
            Text(badges.joinToString(" - "), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(program.days.sortedBy { it.weekday }.joinToString(", ") { Weekdays.name(it.weekday, locale) }, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (program.active) {
                    OutlinedButton(onClick = viewModel::clearActive) { Text(stringResource(R.string.programs_clear_active)) }
                } else {
                    Button(onClick = { viewModel.activate(program.id) }) { Text(stringResource(R.string.programs_set_active)) }
                }
                if (program.source == ProgramSource.SELF) {
                    TextButton(onClick = { onEdit(program.id) }) { Text(stringResource(R.string.programs_edit)) }
                    TextButton(onClick = { viewModel.delete(program.id) }) { Text(stringResource(R.string.programs_delete)) }
                }
            }
        }
    }
}

@Composable
private fun ConfirmDialog(confirm: ProgramsConfirm, viewModel: MyProgramsViewModel) {
    val (title, body) = when (confirm) {
        is ProgramsConfirm.Activate -> stringResource(R.string.programs_switch_title) to stringResource(R.string.programs_switch_body, confirm.program.name)
        ProgramsConfirm.Clear -> stringResource(R.string.programs_clear_title) to stringResource(R.string.programs_clear_body)
        is ProgramsConfirm.Delete -> stringResource(R.string.programs_delete_title) to stringResource(R.string.programs_delete_body, confirm.program.name)
    }
    AlertDialog(
        onDismissRequest = viewModel::cancelConfirm,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { TextButton(onClick = viewModel::confirm) { Text(stringResource(R.string.programs_confirm)) } },
        dismissButton = { TextButton(onClick = viewModel::cancelConfirm) { Text(stringResource(R.string.programs_cancel)) } },
    )
}
