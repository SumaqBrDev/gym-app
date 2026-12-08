package com.stratai.gym.saas.feature.exercise

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stratai.gym.saas.core.data.CatalogRepository
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.ExerciseDetail
import com.stratai.gym.saas.core.data.FailureReason
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ExerciseDetailStatus { LOADING, READY, UNAVAILABLE, FAILED }

/**
 * [exerciseId] is null while the screen is closed. [fallbackName] is what the caller called the exercise: it titles the
 * screen until the detail arrives and when the exercise was retired (404). [imagesRefreshed] tells that the one refresh of
 * the signed image links was already spent.
 */
data class ExerciseDetailState(
    val exerciseId: String? = null,
    val fallbackName: String = "",
    val status: ExerciseDetailStatus = ExerciseDetailStatus.LOADING,
    val detail: ExerciseDetail? = null,
    val imagesRefreshed: Boolean = false,
) {
    val open: Boolean get() = exerciseId != null
    val title: String get() = detail?.name ?: fallbackName

    // Neither the signed URLs nor the description belong in a log.
    override fun toString() = "ExerciseDetailState(exerciseId=$exerciseId, status=$status, images=${detail?.images?.size ?: 0}, imagesRefreshed=$imagesRefreshed)"
}

/**
 * One exercise's detail, opened over the screen that asked for it. It lives in the member's view model store, so the
 * overlay survives rotation and dies with the member's session.
 */
@HiltViewModel
class ExerciseDetailViewModel @Inject constructor(private val catalog: CatalogRepository) : ViewModel() {
    private val mutable = MutableStateFlow(ExerciseDetailState())
    val state: StateFlow<ExerciseDetailState> = mutable.asStateFlow()
    private var loading: Job? = null

    /** Opens [exerciseId]; [fallbackName] is shown while it loads and if the exercise turns out to be retired. */
    fun open(exerciseId: String, fallbackName: String) {
        mutable.value = ExerciseDetailState(exerciseId = exerciseId, fallbackName = fallbackName)
        load(exerciseId)
    }

    fun close() {
        loading?.cancel()
        loading = null
        mutable.value = ExerciseDetailState()
    }

    /** Asks again after a failure that is not "retired". */
    fun retry() {
        val id = mutable.value.exerciseId ?: return
        mutable.update { it.copy(status = ExerciseDetailStatus.LOADING) }
        load(id)
    }

    /**
     * An image did not load, most likely because its signed link expired: fetch the exercise again for fresh links. Only
     * once per opening, so a broken image never loops; what is shown stays if the refresh fails.
     */
    fun refreshOnce() {
        val current = mutable.value
        val id = current.exerciseId ?: return
        if (current.status != ExerciseDetailStatus.READY || current.imagesRefreshed) return
        mutable.update { it.copy(imagesRefreshed = true) }
        loading?.cancel()
        loading = viewModelScope.launch {
            val result = catalog.exercise(id)
            if (result is DataResult.Success && mutable.value.exerciseId == id) mutable.update { it.copy(detail = result.value) }
        }
    }

    // The member's session ended or another one started: nothing of this exercise may linger.
    override fun onCleared() {
        mutable.value = ExerciseDetailState()
    }

    private fun load(id: String) {
        loading?.cancel()
        loading = viewModelScope.launch {
            val result = catalog.exercise(id)
            if (mutable.value.exerciseId != id) return@launch
            mutable.update {
                when (result) {
                    is DataResult.Success -> it.copy(status = ExerciseDetailStatus.READY, detail = result.value)
                    is DataResult.Failure ->
                        it.copy(status = if (result.reason == FailureReason.NOT_FOUND) ExerciseDetailStatus.UNAVAILABLE else ExerciseDetailStatus.FAILED, detail = null)
                }
            }
        }
    }
}
