package com.stratai.gym.saas.feature.trainer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.ProgramSource
import com.stratai.gym.saas.core.data.ProgramsRepository
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.TrainerMember
import com.stratai.gym.saas.core.data.TrainingRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One section of the member detail: still loading, failed (retry it), or there. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>

    data object Failed : Load<Nothing>

    data class Ready<T>(val value: T) : Load<T>
}

enum class Section { PROGRESS, TODAY, PROGRAMS }

/** A one-shot notice after a change did not go through; cleared by [TrainerMemberViewModel.dismissMessage]. */
enum class DetailMessage { DELETE_FAILED }

/** [member] is the one open, null while the list shows. Every section belongs to [member] (and [period] for progress). */
data class TrainerMemberState(
    val member: TrainerMember? = null,
    val period: ProgressPeriod = ProgressPeriod.WEEK,
    val progress: Load<Progress> = Load.Loading,
    val today: Load<Today> = Load.Loading,
    val programs: Load<List<Program>> = Load.Loading,
    val confirmDelete: Program? = null,
    val message: DetailMessage? = null,
    val busy: Boolean = false,
)

/**
 * What a trainer sees of one assigned member, read-only: progress, today's workout and the programs, of which the
 * trainer can delete the ones trainers made. Choosing which program is active is the member's alone.
 */
@HiltViewModel
class TrainerMemberViewModel @Inject constructor(
    private val training: TrainingRepository,
    private val programs: ProgramsRepository,
) : ViewModel() {
    private val mutable = MutableStateFlow(TrainerMemberState())
    val state: StateFlow<TrainerMemberState> = mutable.asStateFlow()
    private val jobs = mutableMapOf<Section, Job>()
    private var shown = false

    /** Opens [member]. The one already open keeps what it has (a rotation); another one starts from nothing. */
    fun open(member: TrainerMember) {
        if (mutable.value.member?.memberId == member.memberId) return
        reset()
        mutable.update { it.copy(member = member) }
        Section.entries.forEach(::load)
    }

    fun close() = reset()

    private fun reset() {
        jobs.values.forEach(Job::cancel)
        jobs.clear()
        shown = false
        mutable.value = TrainerMemberState()
    }

    /** The screen came into view. The first time the loads are under way; coming back (from the builder) reloads. */
    fun onScreenShown() {
        if (!shown) {
            shown = true
        } else if (mutable.value.member != null) {
            Section.entries.forEach(::load)
        }
    }

    /** Shows [period]. Numbers of the other period are dropped at once, so they never sit under the wrong chip. */
    fun selectPeriod(period: ProgressPeriod) {
        if (period == mutable.value.period) return
        mutable.update { it.copy(period = period, progress = Load.Loading) }
        load(Section.PROGRESS)
    }

    fun retry(section: Section) {
        mutable.update {
            when (section) {
                Section.PROGRESS -> if (it.progress is Load.Failed) it.copy(progress = Load.Loading) else it
                Section.TODAY -> if (it.today is Load.Failed) it.copy(today = Load.Loading) else it
                Section.PROGRAMS -> if (it.programs is Load.Failed) it.copy(programs = Load.Loading) else it
            }
        }
        load(section)
    }

    /**
     * Asks for one section. A newer request for it replaces the one in flight, and an answer for a member or period
     * that is no longer open is dropped. Content already on screen stays when a reload fails.
     */
    private fun load(section: Section) {
        val open = mutable.value.member ?: return
        val period = mutable.value.period
        jobs[section]?.cancel()
        jobs[section] = viewModelScope.launch {
            when (section) {
                Section.PROGRESS -> {
                    val result = training.progress(open.memberId, period)
                    apply(open) { if (it.period == period) it.copy(progress = result.into(it.progress)) else it }
                }
                Section.TODAY -> {
                    val result = training.today(open.memberId)
                    apply(open) { it.copy(today = result.into(it.today)) }
                }
                Section.PROGRAMS -> {
                    val result = programs.list(open.memberId)
                    apply(open) { it.copy(programs = result.into(it.programs)) }
                }
            }
        }
    }

    private fun apply(member: TrainerMember, change: (TrainerMemberState) -> TrainerMemberState) =
        mutable.update { if (it.member?.memberId == member.memberId) change(it) else it }

    /** Asks to delete a program a trainer made; the ones the member made are not the trainer's to delete. */
    fun askDelete(programId: String) {
        val list = (mutable.value.programs as? Load.Ready)?.value ?: return
        val program = list.firstOrNull { it.id == programId && it.source == ProgramSource.TRAINER } ?: return
        mutable.update { it.copy(confirmDelete = program) }
    }

    fun cancelDelete() = mutable.update { it.copy(confirmDelete = null) }

    fun confirmDelete() {
        val current = mutable.value
        val member = current.member ?: return
        val program = current.confirmDelete ?: return
        if (current.busy) return
        // A reload that began before this change would answer with the list from before it.
        jobs[Section.PROGRAMS]?.cancel()
        mutable.update { it.copy(busy = true, confirmDelete = null) }
        viewModelScope.launch {
            when (programs.delete(member.memberId, program.id, trackMembership = false)) {
                is DataResult.Success -> apply(member) { state ->
                    state.copy(programs = (state.programs as? Load.Ready)?.let { Load.Ready(it.value.filterNot { p -> p.id == program.id }) } ?: state.programs)
                }
                is DataResult.Failure -> {
                    apply(member) { it.copy(message = DetailMessage.DELETE_FAILED) }
                    load(Section.PROGRAMS)
                }
            }
            apply(member) { it.copy(busy = false) }
        }
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun <T> DataResult<T>.into(current: Load<T>): Load<T> = when (this) {
        is DataResult.Success -> Load.Ready(value)
        is DataResult.Failure -> if (current is Load.Ready) current else Load.Failed
    }
}
