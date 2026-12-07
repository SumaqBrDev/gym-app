package com.stratai.gym.saas.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.TrainingRepository
import com.stratai.gym.saas.core.data.WorkoutDay
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class HomeStatus { LOADING, FAILED, NO_PROGRAM, REST_DAY, SCHEDULED }

/**
 * [makeUp] holds only yesterday's unfinished exercises, and is null when there is nothing left to make up.
 * [readOnly] shows the renewal banner after the server refused a write; the member can still try again.
 */
data class HomeState(
    val status: HomeStatus = HomeStatus.LOADING,
    val today: WorkoutDay? = null,
    val makeUp: WorkoutDay? = null,
    val readOnly: Boolean = false,
)

/** Loads today's workout from the server; every date shown comes from the payload, never from the device clock. */
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val repository: TrainingRepository,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
) : ViewModel() {
    private val mutable = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = mutable.asStateFlow()
    private var shown = false

    init {
        val member = currentMember.id()
        if (member != null) {
            viewModelScope.launch { membership.isExpired(member).collect { expired -> mutable.update { it.copy(readOnly = expired) } } }
        }
        refresh()
    }

    /** The screen came into view. The first time the initial load is already under way; coming back reloads. */
    fun onScreenShown() {
        if (shown) refresh() else shown = true
    }

    /** Reloads. Content already on screen stays visible while it reloads, and when the reload fails. */
    fun refresh() {
        val member = currentMember.id()
        if (member == null) {
            mutable.update { it.copy(status = HomeStatus.FAILED) }
            return
        }
        if (mutable.value.status == HomeStatus.FAILED) mutable.update { it.copy(status = HomeStatus.LOADING) }
        viewModelScope.launch {
            when (val result = repository.today(member)) {
                is DataResult.Success -> mutable.update { result.value.toState(it.readOnly) }
                is DataResult.Failure -> mutable.update { if (it.status == HomeStatus.LOADING) it.copy(status = HomeStatus.FAILED) else it }
            }
        }
    }
}

private fun Today.toState(readOnly: Boolean): HomeState {
    val pending = makeUp?.takeIf { it.unfinished.isNotEmpty() }?.let { it.copy(exercises = it.unfinished) }
    val status = when (state) {
        DayState.SCHEDULED -> HomeStatus.SCHEDULED
        DayState.REST_DAY -> HomeStatus.REST_DAY
        DayState.NO_PROGRAM -> HomeStatus.NO_PROGRAM
    }
    return HomeState(status, today, pending, readOnly)
}
