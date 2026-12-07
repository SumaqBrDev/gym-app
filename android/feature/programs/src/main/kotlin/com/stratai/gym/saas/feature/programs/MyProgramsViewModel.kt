package com.stratai.gym.saas.feature.programs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.ProfileRefresh
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.data.ProgramsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ProgramsStatus { LOADING, FAILED, READY }

/** A one-shot notice after a change did not go through; cleared by [MyProgramsViewModel.dismissMessage]. */
enum class ProgramsMessage { CHANGE_FAILED }

/** What the member is asked to confirm before it happens. */
sealed interface ProgramsConfirm {
    /** Another program is active: switching recomputes the progress with the new one. */
    data class Activate(val program: Program) : ProgramsConfirm

    data object Clear : ProgramsConfirm

    data class Delete(val program: Program) : ProgramsConfirm
}

/** [readOnly] shows the renewal banner after the server refused a write; it never blocks a tap, the server decides. */
data class ProgramsState(
    val status: ProgramsStatus = ProgramsStatus.LOADING,
    val programs: List<Program> = emptyList(),
    val readOnly: Boolean = false,
    val message: ProgramsMessage? = null,
    val confirm: ProgramsConfirm? = null,
    val busy: Boolean = false,
) {
    val activeId: String? get() = programs.firstOrNull { it.active }?.id
}

/** The member's programs: which one is active, and creating, editing and deleting the ones they made themselves. */
@HiltViewModel
class MyProgramsViewModel @Inject constructor(
    private val repository: ProgramsRepository,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
    private val profile: ProfileRefresh,
) : ViewModel() {
    private val mutable = MutableStateFlow(ProgramsState())
    val state: StateFlow<ProgramsState> = mutable.asStateFlow()
    private var shown = false
    private var refreshJob: Job? = null

    init {
        currentMember.id()?.let { member ->
            viewModelScope.launch { membership.isExpired(member).collect { expired -> mutable.update { it.copy(readOnly = expired) } } }
        }
        refresh()
    }

    /** The screen came into view. The first time the initial load is already under way; coming back reloads. */
    fun onScreenShown() {
        if (shown) refresh() else shown = true
    }

    /** Reloads. The list already on screen stays visible while it reloads, and when the reload fails. */
    fun refresh() {
        val member = currentMember.id()
        if (member == null) {
            mutable.update { it.copy(status = ProgramsStatus.FAILED) }
            return
        }
        if (mutable.value.status == ProgramsStatus.FAILED) mutable.update { it.copy(status = ProgramsStatus.LOADING) }
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            when (val result = repository.list(member)) {
                is DataResult.Success -> mutable.update { it.copy(status = ProgramsStatus.READY, programs = result.value) }
                is DataResult.Failure -> mutable.update { if (it.status == ProgramsStatus.LOADING) it.copy(status = ProgramsStatus.FAILED) else it }
            }
        }
    }

    /** Follows [programId]. Switching from another active program asks first; choosing the active one changes nothing. */
    fun activate(programId: String) {
        val program = mutable.value.programs.firstOrNull { it.id == programId } ?: return
        val activeId = mutable.value.activeId
        when {
            activeId == programId -> Unit
            activeId != null -> mutable.update { it.copy(confirm = ProgramsConfirm.Activate(program)) }
            else -> select(programId)
        }
    }

    fun clearActive() {
        if (mutable.value.activeId != null) mutable.update { it.copy(confirm = ProgramsConfirm.Clear) }
    }

    /** Asks to delete a program the member made; programs a trainer assigned cannot be deleted by the member. */
    fun delete(programId: String) {
        val program = mutable.value.programs.firstOrNull { it.id == programId && it.source == ProgramSource.SELF } ?: return
        mutable.update { it.copy(confirm = ProgramsConfirm.Delete(program)) }
    }

    fun confirm() {
        val pending = mutable.value.confirm ?: return
        mutable.update { it.copy(confirm = null) }
        when (pending) {
            is ProgramsConfirm.Activate -> select(pending.program.id)
            ProgramsConfirm.Clear -> select(null)
            is ProgramsConfirm.Delete -> remove(pending.program)
        }
    }

    fun cancelConfirm() = mutable.update { it.copy(confirm = null) }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun select(programId: String?) {
        val member = currentMember.id() ?: return
        if (!startWrite()) return
        viewModelScope.launch {
            when (val result = repository.setActive(member, programId)) {
                is DataResult.Success -> {
                    mutable.update { state -> state.copy(programs = state.programs.map { it.copy(active = it.id == result.value) }) }
                    // `/me` names the active program, and today and progress follow it: the session reads it again.
                    profile.refresh()
                }
                is DataResult.Failure -> fail(member, result.reason)
            }
            endWrite()
        }
    }

    private fun remove(program: Program) {
        val member = currentMember.id() ?: return
        if (!startWrite()) return
        viewModelScope.launch {
            when (val result = repository.delete(member, program.id)) {
                is DataResult.Success -> {
                    mutable.update { state -> state.copy(programs = state.programs.filterNot { it.id == program.id }) }
                    if (program.active) profile.refresh()
                }
                is DataResult.Failure -> fail(member, result.reason)
            }
            endWrite()
        }
    }

    private fun startWrite(): Boolean {
        if (mutable.value.busy) return false
        // A reload that began before this change would answer with the state from before it.
        refreshJob?.cancel()
        mutable.update { it.copy(busy = true) }
        return true
    }

    private fun endWrite() = mutable.update { it.copy(busy = false) }

    /** A refused change may mean the program is gone (deleted elsewhere), so the list is read again. */
    private fun fail(member: String, reason: FailureReason) {
        if (reason == FailureReason.MEMBERSHIP_EXPIRED) {
            membership.markExpired(member)
        } else {
            mutable.update { it.copy(message = ProgramsMessage.CHANGE_FAILED) }
            refresh()
        }
    }
}
