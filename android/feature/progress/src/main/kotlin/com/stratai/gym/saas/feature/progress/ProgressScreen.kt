package com.stratai.gym.saas.feature.progress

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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.designsystem.Notice
import com.stratai.gym.saas.core.i18n.R
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** How much of the plan the member did this week or this month. It reloads whenever it enters the screen. */
@Composable
fun ProgressScreen(viewModel: ProgressViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val locale = LocalConfiguration.current.locales[0]
    LaunchedEffect(Unit) { viewModel.onScreenShown() }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        if (state.readOnly) Notice(stringResource(R.string.membership_expired_title), stringResource(R.string.membership_expired_body))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProgressPeriod.entries.forEach { period ->
                FilterChip(
                    selected = state.period == period,
                    onClick = { viewModel.selectPeriod(period) },
                    label = { Text(stringResource(period.label())) },
                )
            }
        }
        when (state.status) {
            ProgressStatus.LOADING -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            ProgressStatus.FAILED -> {
                Text(stringResource(R.string.home_error_title), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.home_error_body))
                Button(onClick = viewModel::refresh) { Text(stringResource(R.string.retry)) }
            }
            ProgressStatus.NO_PROGRAM -> Text(stringResource(R.string.home_no_program))
            ProgressStatus.NO_PLAN -> Text(stringResource(R.string.progress_no_plan))
            ProgressStatus.OK -> state.progress?.let { Summary(it, locale) }
        }
    }
}

private fun ProgressPeriod.label(): Int = when (this) {
    ProgressPeriod.WEEK -> R.string.progress_period_week
    ProgressPeriod.MONTH -> R.string.progress_period_month
}

@Composable
private fun Summary(progress: Progress, locale: Locale) {
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    val percent = progress.percent ?: 0
    val headline = stringResource(R.string.progress_percent, percent)
    Text(stringResource(R.string.progress_range, format.format(progress.from), format.format(progress.to)), style = MaterialTheme.typography.bodyMedium)
    Text(headline, style = MaterialTheme.typography.displaySmall)
    LinearProgressIndicator(
        progress = { percent / 100f },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = headline },
    )
    Text(stringResource(R.string.progress_exercises, progress.executed, progress.planned), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.progress_days, progress.attendedDays, progress.plannedDays), style = MaterialTheme.typography.bodyLarge)
}
