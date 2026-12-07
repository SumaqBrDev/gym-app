package com.stratai.gym.saas.feature.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.ProgressState
import com.stratai.gym.saas.core.data.TrainingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ProgressStatus { LOADING, FAILED, OK, NO_PROGRAM, NO_PLAN }

/** [progress] always belongs to [period]; it is null while that period loads or when it could not be loaded. */
data class ProgressUiState(
    val status: ProgressStatus = ProgressStatus.LOADING,
    val period: ProgressPeriod = ProgressPeriod.WEEK,
    val progress: Progress? = null,
    val readOnly: Boolean = false,
)

/** The member's progress for a week or a month, as the server counts it on the calendar of the gym. */
@HiltViewModel
class ProgressViewModel @Inject constructor(
    private val repository: TrainingRepository,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
) : ViewModel() {
    private val mutable = MutableStateFlow(ProgressUiState())
    val state: StateFlow<ProgressUiState> = mutable.asStateFlow()
    private var loading: Job? = null
    private var shown = false

    init {
        currentMember.id()?.let { member ->
            viewModelScope.launch { membership.isExpired(member).collect { expired -> mutable.update { it.copy(readOnly = expired) } } }
        }
        load()
    }

    /** The screen came into view. The first time the initial load is already under way; coming back reloads. */
    fun onScreenShown() {
        if (shown) load() else shown = true
    }

    /** Shows [period]. Numbers of the other period are dropped at once, so they never sit under the wrong tab. */
    fun selectPeriod(period: ProgressPeriod) {
        if (period == mutable.value.period) return
        mutable.update { it.copy(period = period, status = ProgressStatus.LOADING, progress = null) }
        load()
    }

    /** Loads the selected period again, for the retry button. */
    fun refresh() {
        if (mutable.value.status == ProgressStatus.FAILED) mutable.update { it.copy(status = ProgressStatus.LOADING) }
        load()
    }

    /**
     * Asks for the selected period. A newer request replaces the one in flight, so a late answer never lands on
     * another period. Content already on screen stays when a reload fails.
     */
    private fun load() {
        val member = currentMember.id()
        if (member == null) {
            mutable.update { it.copy(status = ProgressStatus.FAILED) }
            return
        }
        val period = mutable.value.period
        loading?.cancel()
        loading = viewModelScope.launch {
            when (val result = repository.progress(member, period)) {
                is DataResult.Success -> mutable.update { current ->
                    if (current.period == period) current.copy(status = result.value.state.toStatus(), progress = result.value) else current
                }
                is DataResult.Failure -> mutable.update { current ->
                    if (current.period == period && current.progress == null) current.copy(status = ProgressStatus.FAILED) else current
                }
            }
        }
    }
}

private fun ProgressState.toStatus() = when (this) {
    ProgressState.OK -> ProgressStatus.OK
    ProgressState.NO_PROGRAM -> ProgressStatus.NO_PROGRAM
    ProgressState.NO_PLAN -> ProgressStatus.NO_PLAN
}
