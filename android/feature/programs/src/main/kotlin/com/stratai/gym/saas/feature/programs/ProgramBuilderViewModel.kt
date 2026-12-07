package com.stratai.gym.saas.feature.programs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.CatalogExercise
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DraftError
import com.stratai.gym.saas.core.data.DraftExercise
import com.stratai.gym.saas.core.data.DraftField
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.ProgramDraft
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.data.ProgramsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BuilderStatus { IDLE, LOADING, FAILED, EDITING, CLOSED }

/** A one-shot notice after a save did not go through; cleared by [ProgramBuilderViewModel.dismissMessage]. */
enum class BuilderMessage {
    SAVE_FAILED,
    TOO_MANY_PROGRAMS,

    /** The request got no answer, and creating has no idempotency key: the program may exist already. */
    MAYBE_CREATED,

    /** A trainer: the member already has 20 programs from trainers. */
    MEMBER_TOO_MANY_PROGRAMS,

    /** A trainer: the request got no answer, so the member may already have the program. */
    MEMBER_MAYBE_CREATED,
}

/**
 * Whose program the builder works on and which programs it may edit. Without one, the signed-in member builds their
 * own (SELF) programs; a trainer targets an assigned member and may only touch TRAINER programs.
 */
data class BuilderTarget(val memberId: String, val source: ProgramSource)

/** The exercise search of one day. [results] stay on screen while the next search is [loading]. */
data class ExercisePicker(
    val weekday: Int,
    val query: String = "",
    val results: List<CatalogExercise> = emptyList(),
    val loading: Boolean = true,
    val failed: Boolean = false,
)

/** [errors] only show after the first attempt to save, then follow every edit. [dirty] is what the unsaved-changes guard asks. */
data class BuilderState(
    val status: BuilderStatus = BuilderStatus.IDLE,
    val programId: String? = null,
    val target: BuilderTarget? = null,
    val initial: ProgramDraft = ProgramDraft.Empty,
    val draft: ProgramDraft = ProgramDraft.Empty,
    val showErrors: Boolean = false,
    val saving: Boolean = false,
    val readOnly: Boolean = false,
    val message: BuilderMessage? = null,
    val picker: ExercisePicker? = null,
    val confirmDiscard: Boolean = false,
) {
    /** The builder route: true from [ProgramBuilderViewModel.start] until [ProgramBuilderViewModel.reset], across tab switches. */
    val building: Boolean get() = status != BuilderStatus.IDLE
    val dirty: Boolean get() = draft != initial
    val errors: Map<DraftField, DraftError> get() = if (showErrors) draft.validate() else emptyMap()
}

/** Builds or edits a program of the member's own, or a trainer's for an assigned member. One instance serves the builder screen for create and edit alike. */
@HiltViewModel
class ProgramBuilderViewModel @Inject constructor(
    private val repository: ProgramsRepository,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
) : ViewModel() {
    private val mutable = MutableStateFlow(BuilderState())
    val state: StateFlow<BuilderState> = mutable.asStateFlow()

    private var searchJob: Job? = null
    private var loadJob: Job? = null
    private var newRows = 0

    init {
        currentMember.id()?.let { member ->
            viewModelScope.launch { membership.isExpired(member).collect { expired -> mutable.update { it.copy(readOnly = expired) } } }
        }
    }

    /**
     * Opens the builder for a new program ([programId] null) or to edit one. Called again for the one already open
     * (after a rotation) it keeps what the member is typing; a closed builder starts over. A new program only keeps
     * a draft that is itself a new one: it never carries the ids of an existing program, loading or loaded. A [target]
     * (a trainer's) is part of what is open: another member's builder starts over.
     */
    fun start(programId: String?, target: BuilderTarget? = null) {
        val current = mutable.value
        if (current.status != BuilderStatus.IDLE && current.status != BuilderStatus.CLOSED && current.programId == programId && current.target == target) return
        searchJob?.cancel()
        loadJob?.cancel()
        mutable.update { BuilderState(readOnly = it.readOnly, programId = programId, target = target) }
        if (programId == null) mutable.update { it.copy(status = BuilderStatus.EDITING) } else load(programId)
    }

    fun retry() {
        mutable.value.programId?.let(::load)
    }

    /** The member the program is for: the target of a trainer, else the signed-in member. */
    private fun memberId(): String? = mutable.value.target?.memberId ?: currentMember.id()

    private fun load(programId: String) {
        val member = memberId()
        val source = mutable.value.target?.source ?: ProgramSource.SELF
        if (member == null) {
            mutable.update { it.copy(status = BuilderStatus.FAILED) }
            return
        }
        mutable.update { it.copy(status = BuilderStatus.LOADING) }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val program = (repository.get(member, programId) as? DataResult.Success)?.value?.takeIf { it.source == source }
            mutable.update {
                // The builder may have been closed, reset or restarted for another program while this was loading.
                if (it.programId != programId || it.status != BuilderStatus.LOADING) {
                    it
                } else if (program == null) {
                    it.copy(status = BuilderStatus.FAILED)
                } else {
                    ProgramDraft.from(program).let { draft -> it.copy(status = BuilderStatus.EDITING, initial = draft, draft = draft) }
                }
            }
        }
    }

    fun setName(value: String) = edit { it.setName(value) }

    fun addDay(weekday: Int) = edit { it.addDay(weekday) }

    fun removeDay(weekday: Int) = edit { it.removeDay(weekday) }

    fun setLabel(weekday: Int, value: String) = edit { it.setLabel(weekday, value) }

    /** [text] is what the field holds; anything that is not a whole number leaves the value empty, which validation reports. */
    fun setSets(weekday: Int, key: String, text: String) = edit { draft -> draft.changeExercise(weekday, key) { it.copy(sets = text.toNumber()) } }

    fun setReps(weekday: Int, key: String, text: String) = edit { draft -> draft.changeExercise(weekday, key) { it.copy(reps = text.toNumber()) } }

    fun removeExercise(weekday: Int, key: String) = edit { it.removeExercise(weekday, key) }

    fun moveExercise(weekday: Int, key: String, delta: Int) = edit { it.moveExercise(weekday, key, delta) }

    private fun edit(change: (ProgramDraft) -> ProgramDraft) = mutable.update { it.copy(draft = change(it.draft)) }

    fun openPicker(weekday: Int) {
        mutable.update { it.copy(picker = ExercisePicker(weekday)) }
        loadResults("")
    }

    /** Searches [text] once the typing pauses; only the last text is searched. */
    fun search(text: String) {
        if (mutable.value.picker == null) return
        mutable.update { state -> state.copy(picker = state.picker?.copy(query = text, loading = true, failed = false)) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            runSearch(text)
        }
    }

    fun retrySearch() {
        val query = mutable.value.picker?.query ?: return
        mutable.update { state -> state.copy(picker = state.picker?.copy(loading = true, failed = false)) }
        loadResults(query)
    }

    private fun loadResults(text: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch { runSearch(text) }
    }

    private suspend fun runSearch(text: String) {
        val member = memberId()
        if (member == null) {
            mutable.update { state -> state.copy(picker = state.picker?.copy(loading = false, failed = true)) }
            return
        }
        val result = repository.exercises(member, text)
        mutable.update { state ->
            val picker = state.picker ?: return@update state
            when (result) {
                is DataResult.Success -> state.copy(picker = picker.copy(results = result.value, loading = false, failed = false))
                is DataResult.Failure -> state.copy(picker = picker.copy(loading = false, failed = true))
            }
        }
    }

    fun closePicker() {
        searchJob?.cancel()
        mutable.update { it.copy(picker = null) }
    }

    /** Adds the exercise to the day the picker was opened for, as a new row with default sets and reps. */
    fun pick(exercise: CatalogExercise) {
        val weekday = mutable.value.picker?.weekday ?: return
        val row = DraftExercise("new-${newRows++}", null, exercise.id, exercise.name, DEFAULT_SETS, DEFAULT_REPS)
        searchJob?.cancel()
        mutable.update { it.copy(draft = it.draft.addExercise(weekday, row), picker = null) }
    }

    /** Sends the draft once it is valid. The server decides whether the membership allows it. */
    fun save() {
        val member = memberId() ?: return
        val current = mutable.value
        if (current.saving || current.status != BuilderStatus.EDITING) return
        if (current.draft.validate().isNotEmpty()) {
            mutable.update { it.copy(showErrors = true) }
            return
        }
        mutable.update { it.copy(saving = true, showErrors = true, message = null) }
        val programId = current.programId
        viewModelScope.launch {
            val result = if (programId == null) repository.create(member, current.draft) else repository.replace(member, programId, current.draft)
            when (result) {
                is DataResult.Success -> mutable.update { it.copy(saving = false, status = BuilderStatus.CLOSED) }
                is DataResult.Failure -> {
                    val forMember = current.target != null
                    // The renewal flag is the signed-in member's own; a trainer's refused write marks nothing.
                    if (result.reason == FailureReason.MEMBERSHIP_EXPIRED && !forMember) membership.markExpired(member)
                    mutable.update { it.copy(saving = false, message = messageFor(result.reason, creating = programId == null, forMember = forMember)) }
                }
            }
        }
    }

    private fun messageFor(reason: FailureReason, creating: Boolean, forMember: Boolean): BuilderMessage? = when (reason) {
        FailureReason.MEMBERSHIP_EXPIRED -> if (forMember) BuilderMessage.SAVE_FAILED else null
        FailureReason.TOO_MANY_PROGRAMS -> if (forMember) BuilderMessage.MEMBER_TOO_MANY_PROGRAMS else BuilderMessage.TOO_MANY_PROGRAMS
        FailureReason.NETWORK, FailureReason.SERVER ->
            if (!creating) BuilderMessage.SAVE_FAILED else if (forMember) BuilderMessage.MEMBER_MAYBE_CREATED else BuilderMessage.MAYBE_CREATED
        else -> BuilderMessage.SAVE_FAILED
    }

    /** Leaves when nothing changed; with unsaved changes it asks first. */
    fun back() {
        if (mutable.value.dirty) mutable.update { it.copy(confirmDiscard = true) } else close()
    }

    fun keepEditing() = mutable.update { it.copy(confirmDiscard = false) }

    fun discard() = close()

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    /** The screen saw the builder close and left: forget the draft, so the next visit never meets a stale closed state. */
    fun reset() {
        searchJob?.cancel()
        loadJob?.cancel()
        mutable.update { BuilderState(readOnly = it.readOnly) }
    }

    private fun close() {
        searchJob?.cancel()
        loadJob?.cancel()
        mutable.update { it.copy(status = BuilderStatus.CLOSED, confirmDiscard = false, picker = null) }
    }

    private fun String.toNumber(): Int? = trim().takeIf { it.length <= MAX_DIGITS }?.toIntOrNull()

    private companion object {
        const val SEARCH_PAUSE_MS = 300L
        const val DEFAULT_SETS = 3
        const val DEFAULT_REPS = 10
        const val MAX_DIGITS = 9
    }
}
