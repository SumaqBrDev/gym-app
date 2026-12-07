package com.stratai.gym.saas.feature.trainer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.ProgressState
import com.stratai.gym.saas.core.data.TrainerMember
import com.stratai.gym.saas.core.data.TrainerRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MembersStatus { LOADING, FAILED, READY }

/**
 * [members] are in the server's order. [refreshing] is a reload on top of a list already shown; [refreshFailed] says the
 * last reload did not work and the list is the previous one.
 */
data class MembersState(
    val status: MembersStatus = MembersStatus.LOADING,
    val members: List<TrainerMember> = emptyList(),
    val query: String = "",
    val refreshing: Boolean = false,
    val refreshFailed: Boolean = false,
) {
    val filtering: Boolean get() = query.isNotBlank()

    /** The members whose name or username contains the search text, ignoring case. */
    val visible: List<TrainerMember>
        get() {
            val text = query.trim()
            return if (text.isEmpty()) {
                members
            } else {
                members.filter { it.displayName.contains(text, ignoreCase = true) || it.username.contains(text, ignoreCase = true) }
            }
        }
}

/** What the row of a member says about their month. */
sealed interface MemberProgressLabel {
    data class Percent(val value: Int) : MemberProgressLabel

    /** The member has no active program. */
    data object NoProgram : MemberProgressLabel

    /** The active program has no training days this month. */
    data object NoPlan : MemberProgressLabel

    /** The server sent nothing to show. */
    data object NoData : MemberProgressLabel
}

fun TrainerMember.label(): MemberProgressLabel {
    val progress = monthly ?: return MemberProgressLabel.NoData
    return when (progress.state) {
        ProgressState.OK -> progress.percent?.let { MemberProgressLabel.Percent(it) } ?: MemberProgressLabel.NoData
        ProgressState.NO_PROGRAM -> MemberProgressLabel.NoProgram
        ProgressState.NO_PLAN -> MemberProgressLabel.NoPlan
    }
}

/** The members assigned to the trainer with their progress this month, searchable on the phone. */
@HiltViewModel
class TrainerMembersViewModel @Inject constructor(private val repository: TrainerRepository) : ViewModel() {
    private val mutable = MutableStateFlow(MembersState())
    val state: StateFlow<MembersState> = mutable.asStateFlow()
    private var job: Job? = null
    private var shown = false

    init {
        refresh()
    }

    /** The screen came into view. The first time the initial load is already under way; coming back reloads. */
    fun onScreenShown() {
        if (shown) refresh() else shown = true
    }

    fun setQuery(text: String) = mutable.update { it.copy(query = text) }

    /** Reloads. A newer reload replaces one in flight; the list on screen stays when the reload fails. */
    fun refresh() {
        mutable.update { if (it.status == MembersStatus.FAILED) it.copy(status = MembersStatus.LOADING) else it.copy(refreshing = true) }
        job?.cancel()
        job = viewModelScope.launch {
            when (val result = repository.members()) {
                is DataResult.Success ->
                    mutable.update { it.copy(status = MembersStatus.READY, members = result.value, refreshing = false, refreshFailed = false) }
                is DataResult.Failure ->
                    mutable.update {
                        if (it.status == MembersStatus.LOADING) it.copy(status = MembersStatus.FAILED, refreshing = false) else it.copy(refreshing = false, refreshFailed = true)
                    }
            }
        }
    }
}
