package com.stratai.gym.saas.feature.training

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.ActiveProgramHint
import com.stratai.gym.saas.core.data.CurrentMember
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.TrainingRepository
import com.stratai.gym.saas.core.data.WorkoutDay
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TrainingStatus { LOADING, FAILED, NO_PROGRAM, READY }

/** A one-shot notice shown after a write did not go through; cleared by [TrainingViewModel.dismissMessage]. */
enum class TrainingMessage { LOG_FAILED, DATE_NOT_ALLOWED }

/**
 * [today] and [makeUp] are the days the server says can be logged, with the server's own dates: a log always carries
 * the [WorkoutDay.scheduledDate] of the day it belongs to. [readOnly] shows the renewal banner after the server refused a write; it never blocks a tap, the server decides.
 */
data class TrainingState(
    val status: TrainingStatus = TrainingStatus.LOADING,
    val program: Program? = null,
    val today: WorkoutDay? = null,
    val makeUp: WorkoutDay? = null,
    val readOnly: Boolean = false,
    val message: TrainingMessage? = null,
) {
    fun dayFor(date: LocalDate): WorkoutDay? = listOfNotNull(today, makeUp).firstOrNull { it.scheduledDate == date }

    fun withDay(date: LocalDate, change: (WorkoutDay) -> WorkoutDay): TrainingState = copy(
        today = today?.let { if (it.scheduledDate == date) change(it) else it },
        makeUp = makeUp?.let { if (it.scheduledDate == date) change(it) else it },
    )
}

/** The active program and exercise logging, optimistic with rollback: the UI never waits for the server to react. */
@HiltViewModel
class TrainingViewModel @Inject constructor(
    private val repository: TrainingRepository,
    private val currentMember: CurrentMember,
    private val membership: MembershipStatus,
    private val activeProgram: ActiveProgramHint = ActiveProgramHint { null },
) : ViewModel() {
    private val mutable = MutableStateFlow(TrainingState())
    val state: StateFlow<TrainingState> = mutable.asStateFlow()

    // Writes in flight, keyed by date and target; only touched from the main dispatcher.
    private val inFlight = mutableSetOf<String>()

    // Counts finished writes: a reload that started before one finished may carry the state from before it.
    private var writesFinished = 0
    private var refreshQueued = false
    private var shown = false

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

    /**
     * Reloads. Content already on screen stays visible while it reloads, and when the reload fails. While a write is
     * in flight the reload waits for it, and an answer that a finished write may have outdated is asked for again,
     * so a checked exercise never flickers back.
     */
    fun refresh() {
        val member = currentMember.id()
        if (member == null) {
            mutable.update { it.copy(status = TrainingStatus.FAILED) }
            return
        }
        if (inFlight.isNotEmpty()) {
            refreshQueued = true
            return
        }
        if (mutable.value.status == TrainingStatus.FAILED) mutable.update { it.copy(status = TrainingStatus.LOADING) }
        val writesBefore = writesFinished
        viewModelScope.launch {
            // The program `/me` named is fetched alongside today; today stays the judge of which program is active.
            val (today, program) = coroutineScope {
                val hinted = activeProgram.id()
                val early = hinted?.let { id -> async(start = CoroutineStart.UNDISPATCHED) { repository.program(member, id) } }
                val today = (repository.today(member) as? DataResult.Success)?.value
                val programId = today?.programId
                val loaded = when {
                    programId == null -> null
                    programId == hinted -> early?.await()
                    else -> repository.program(member, programId)
                }
                early?.cancel()
                today to (loaded as? DataResult.Success)?.value
            }
            val programId = today?.programId
            if (writesFinished != writesBefore || inFlight.isNotEmpty()) {
                refresh()
                return@launch
            }
            mutable.update { current ->
                when {
                    today == null || (programId != null && program == null) ->
                        if (current.status == TrainingStatus.LOADING) current.copy(status = TrainingStatus.FAILED) else current
                    today.state == DayState.NO_PROGRAM -> current.copy(status = TrainingStatus.NO_PROGRAM, program = null, today = null, makeUp = null)
                    else -> current.copy(status = TrainingStatus.READY, program = program, today = today.today, makeUp = today.makeUp)
                }
            }
        }
    }

    /** Checks the exercise if it is open and unchecks it if it is done, for the day with this server date. */
    fun toggleExercise(scheduledDate: LocalDate, exerciseId: String) {
        val member = currentMember.id() ?: return
        val key = "$scheduledDate|$exerciseId"
        val day = mutable.value.dayFor(scheduledDate) ?: return
        val before = day.exercises.firstOrNull { it.id == exerciseId }?.completed ?: return
        val attendedBefore = day.attended
        if (!inFlight.add(key)) return
        // The server counts a day as attended when it is flagged or has any log, so a log marks it at once.
        setCompleted(scheduledDate, exerciseId, !before, attended = if (!before) true else attendedBefore)
        viewModelScope.launch {
            val result = repository.setExercise(member, scheduledDate, exerciseId, !before)
            if (result is DataResult.Failure) {
                setCompleted(scheduledDate, exerciseId, before, attended = attendedBefore)
                fail(member, result.reason)
            }
            writeFinished(key)
        }
    }

    /** Flips the attendance of the day with this server date; a day with a logged exercise counts as attended anyway. */
    fun toggleAttendance(scheduledDate: LocalDate) {
        val member = currentMember.id() ?: return
        val key = "attendance|$scheduledDate"
        val before = mutable.value.dayFor(scheduledDate)?.attended ?: return
        if (!inFlight.add(key)) return
        setAttended(scheduledDate, !before)
        viewModelScope.launch {
            val result = repository.setAttendance(member, scheduledDate, !before)
            when (result) {
                is DataResult.Success -> setAttended(scheduledDate, result.value)
                is DataResult.Failure -> {
                    setAttended(scheduledDate, before)
                    fail(member, result.reason)
                }
            }
            writeFinished(key)
        }
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun writeFinished(key: String) {
        inFlight.remove(key)
        writesFinished++
        if (inFlight.isEmpty() && refreshQueued) {
            refreshQueued = false
            refresh()
        }
    }

    private fun setCompleted(date: LocalDate, exerciseId: String, completed: Boolean, attended: Boolean) =
        mutable.update { it.withDay(date) { day -> day.withCompleted(exerciseId, completed).copy(attended = attended) } }

    private fun setAttended(date: LocalDate, attended: Boolean) = mutable.update { it.withDay(date) { day -> day.copy(attended = attended) } }

    private fun fail(member: String, reason: FailureReason) {
        when (reason) {
            FailureReason.MEMBERSHIP_EXPIRED -> membership.markExpired(member)
            FailureReason.LOG_DATE_NOT_ALLOWED -> {
                // The day rolled over or the plan changed: show what the server says is loggable now.
                mutable.update { it.copy(message = TrainingMessage.DATE_NOT_ALLOWED) }
                refresh()
            }
            FailureReason.NETWORK, FailureReason.SERVER, FailureReason.OTHER, FailureReason.TOO_MANY_PENDING_UPLOADS, FailureReason.CONFLICT,
            FailureReason.PAYLOAD_TOO_LARGE, FailureReason.BAD_REQUEST, FailureReason.UPLOAD_LINK_EXPIRED, FailureReason.TOO_MANY_PROGRAMS, FailureReason.NOT_FOUND -> mutable.update { it.copy(message = TrainingMessage.LOG_FAILED) }
        }
    }
}
