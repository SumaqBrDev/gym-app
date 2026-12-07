package com.stratai.gym.saas.feature.trainer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.TrainerMember
import com.stratai.gym.saas.core.i18n.R

/** The trainer's members with their progress this month, a search box and a refresh button. It reloads whenever it enters the screen. */
@Composable
fun MemberListScreen(onOpen: (TrainerMember) -> Unit, viewModel: TrainerMembersViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.onScreenShown() }
    Column(Modifier.fillMaxSize().padding(16.dp), Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Text(stringResource(R.string.trainer_members_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = viewModel::refresh, enabled = !state.refreshing) { Text(stringResource(R.string.trainer_refresh)) }
        }
        when (state.status) {
            MembersStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            MembersStatus.FAILED -> {
                Text(stringResource(R.string.trainer_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
            }
            MembersStatus.READY -> Members(state, viewModel, onOpen)
        }
    }
}

@Composable
private fun Members(state: MembersState, viewModel: TrainerMembersViewModel, onOpen: (TrainerMember) -> Unit) {
    if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (state.refreshFailed) Text(stringResource(R.string.trainer_refresh_failed), color = MaterialTheme.colorScheme.error)
    if (state.members.isEmpty()) {
        Text(stringResource(R.string.trainer_empty))
        return
    }
    OutlinedTextField(
        value = state.query,
        onValueChange = viewModel::setQuery,
        label = { Text(stringResource(R.string.trainer_search)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (state.visible.isEmpty()) Text(stringResource(R.string.trainer_no_match))
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.visible, key = { it.memberId }) { member -> MemberRow(member, onOpen) }
    }
}

@Composable
private fun MemberRow(member: TrainerMember, onOpen: (TrainerMember) -> Unit) {
    val label = member.label()
    val summary = when (label) {
        is MemberProgressLabel.Percent -> stringResource(R.string.trainer_member_percent, label.value)
        MemberProgressLabel.NoProgram -> stringResource(R.string.trainer_state_no_program)
        MemberProgressLabel.NoPlan -> stringResource(R.string.trainer_state_no_plan)
        MemberProgressLabel.NoData -> stringResource(R.string.trainer_state_no_data)
    }
    // One tap target for the whole card; the name and the month are read together.
    Card(Modifier.fillMaxWidth().clickable { onOpen(member) }) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
            Text(member.displayName, style = MaterialTheme.typography.titleMedium)
            Text(member.username, style = MaterialTheme.typography.bodySmall)
            Text(summary, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
            if (label is MemberProgressLabel.Percent) LinearProgressIndicator(progress = { label.value / 100f }, modifier = Modifier.fillMaxWidth())
        }
    }
}
