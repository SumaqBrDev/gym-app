package com.stratai.gym.saas.feature.exercise

import com.stratai.gym.saas.core.data.CatalogRepository
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.ExerciseDetail
import com.stratai.gym.saas.core.data.ExerciseImage
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.FakeCatalogRepository
import com.stratai.gym.saas.core.data.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ExerciseDetailViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeCatalogRepository()
    private val viewModel = ExerciseDetailViewModel(repository)

    private fun detail(urlSuffix: String = "a", images: Int = 3) = ExerciseDetail(
        id = "ex-1",
        name = "Bench press",
        description = "Lie back.\n\nPress.",
        images = (1..images).map { ExerciseImage(it, "media-$it", "https://cdn.example/$it?sig=$urlSuffix") },
    )

    @Test
    fun `it starts closed and loads nothing`() {
        assertFalse(viewModel.state.value.open)
        assertEquals(emptyList<String>(), repository.calls)
    }

    @Test
    fun `opening shows the loading state with the name the caller knows, then the detail`() {
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        repository.answer = DataResult.Success(detail())

        viewModel.open("ex-1", "Press de banca")

        assertTrue(viewModel.state.value.open)
        assertEquals(ExerciseDetailStatus.LOADING, viewModel.state.value.status)
        assertEquals("Press de banca", viewModel.state.value.title)

        gate.complete(Unit)

        assertEquals(ExerciseDetailStatus.READY, viewModel.state.value.status)
        assertEquals("Bench press", viewModel.state.value.title)
        assertEquals(3, viewModel.state.value.detail!!.images.size)
        assertEquals(listOf("ex-1"), repository.calls)
    }

    @Test
    fun `a retired exercise is unavailable and keeps the name the caller passed`() {
        repository.answer = DataResult.Failure(FailureReason.NOT_FOUND)

        viewModel.open("ex-1", "Old lift")

        assertEquals(ExerciseDetailStatus.UNAVAILABLE, viewModel.state.value.status)
        assertEquals("Old lift", viewModel.state.value.title)
        assertNull(viewModel.state.value.detail)
    }

    @Test
    fun `any other failure can be retried`() {
        repository.answer = DataResult.Failure(FailureReason.NETWORK)
        viewModel.open("ex-1", "Bench")
        assertEquals(ExerciseDetailStatus.FAILED, viewModel.state.value.status)

        repository.answer = DataResult.Success(detail())
        viewModel.retry()

        assertEquals(ExerciseDetailStatus.READY, viewModel.state.value.status)
        assertEquals(listOf("ex-1", "ex-1"), repository.calls)
    }

    @Test
    fun `closing forgets everything and a late answer does not reopen it`() {
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        repository.answer = DataResult.Success(detail())
        viewModel.open("ex-1", "Bench")

        viewModel.close()
        gate.complete(Unit)

        assertFalse(viewModel.state.value.open)
        assertNull(viewModel.state.value.detail)
    }

    @Test
    fun `opening another exercise drops the previous answer`() {
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        repository.exercises["ex-1"] = DataResult.Success(detail())
        repository.exercises["ex-2"] = DataResult.Success(detail().copy(id = "ex-2", name = "Squat"))
        viewModel.open("ex-1", "Bench")
        viewModel.open("ex-2", "Squat")

        gate.complete(Unit)

        assertEquals("ex-2", viewModel.state.value.exerciseId)
        assertEquals("Squat", viewModel.state.value.title)
    }

    @Test
    fun `a failed image refreshes the signed urls exactly once`() {
        repository.answer = DataResult.Success(detail("old"))
        viewModel.open("ex-1", "Bench")
        repository.answer = DataResult.Success(detail("new"))

        viewModel.refreshOnce()
        viewModel.refreshOnce()

        assertEquals(listOf("ex-1", "ex-1"), repository.calls)
        assertTrue(viewModel.state.value.imagesRefreshed)
        assertEquals("https://cdn.example/1?sig=new", viewModel.state.value.detail!!.images.first().url)
    }

    @Test
    fun `a refresh that fails keeps what is shown and does not try again`() {
        repository.answer = DataResult.Success(detail("old"))
        viewModel.open("ex-1", "Bench")
        repository.answer = DataResult.Failure(FailureReason.NETWORK)

        viewModel.refreshOnce()
        viewModel.refreshOnce()

        assertEquals(ExerciseDetailStatus.READY, viewModel.state.value.status)
        assertEquals("https://cdn.example/1?sig=old", viewModel.state.value.detail!!.images.first().url)
        assertEquals(2, repository.calls.size)
    }

    @Test
    fun `opening again gives the next exercise its own refresh`() {
        repository.answer = DataResult.Success(detail())
        viewModel.open("ex-1", "Bench")
        viewModel.refreshOnce()

        viewModel.open("ex-1", "Bench")

        assertFalse(viewModel.state.value.imagesRefreshed)
    }

    @Test
    fun `refreshing while closed or not showing a detail does nothing`() {
        viewModel.refreshOnce()
        assertEquals(emptyList<String>(), repository.calls)

        repository.answer = DataResult.Failure(FailureReason.NOT_FOUND)
        viewModel.open("ex-1", "Bench")
        viewModel.refreshOnce()
        assertEquals(1, repository.calls.size)
    }

    @Test
    fun `a refresh in flight when the screen closes does not reopen it`() {
        repository.answer = DataResult.Success(detail("old"))
        viewModel.open("ex-1", "Bench")
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        repository.answer = DataResult.Success(detail("new"))
        viewModel.refreshOnce()

        viewModel.close()
        gate.complete(Unit)

        assertFalse(viewModel.state.value.open)
        assertNull(viewModel.state.value.detail)
    }

    @Test
    fun `a refresh in flight when another exercise opens does not replace it`() {
        repository.exercises["ex-1"] = DataResult.Success(detail("old"))
        viewModel.open("ex-1", "Bench")
        val gate = CompletableDeferred<Unit>()
        repository.gate = gate
        repository.exercises["ex-1"] = DataResult.Success(detail("new"))
        repository.exercises["ex-2"] = DataResult.Success(detail().copy(id = "ex-2", name = "Squat"))
        viewModel.refreshOnce()

        viewModel.open("ex-2", "Squat")
        gate.complete(Unit)

        assertEquals("ex-2", viewModel.state.value.exerciseId)
        assertEquals("Squat", viewModel.state.value.title)
    }

    @Test
    fun `the guards drop an answer even when its request could not be cancelled`() {
        val slow = UncancellableCatalog()
        val model = ExerciseDetailViewModel(slow)
        slow.answers["ex-1"] = DataResult.Success(detail("a"))
        slow.answers["ex-2"] = DataResult.Success(detail().copy(id = "ex-2", name = "Squat"))
        model.open("ex-1", "Bench")
        // Only the refresh of ex-1 is slow: ex-2 has loaded by the time it answers.
        val late = CompletableDeferred<Unit>()
        slow.gates["ex-1"] = late
        model.refreshOnce()
        model.close()
        model.open("ex-2", "Squat")
        late.complete(Unit)

        assertEquals("ex-2", model.state.value.exerciseId)
        assertEquals("Squat", model.state.value.detail!!.name)
    }

    @Test
    fun `a refresh that finds the exercise gone keeps what is shown`() {
        repository.answer = DataResult.Success(detail("old"))
        viewModel.open("ex-1", "Bench")
        repository.answer = DataResult.Failure(FailureReason.NOT_FOUND)

        viewModel.refreshOnce()

        assertEquals(ExerciseDetailStatus.READY, viewModel.state.value.status)
        assertEquals("https://cdn.example/1?sig=old", viewModel.state.value.detail!!.images.first().url)
    }

    @Test
    fun `the state prints without the signed urls`() {
        repository.answer = DataResult.Success(detail("secret"))
        viewModel.open("ex-1", "Bench")

        assertFalse(viewModel.state.value.toString().contains("secret"))
    }

    /** Answers even when the caller was cancelled meanwhile, so only the view model's own guards can drop a stale answer. */
    private class UncancellableCatalog : CatalogRepository {
        val answers = mutableMapOf<String, DataResult<ExerciseDetail>>()
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()

        override suspend fun exercise(exerciseId: String): DataResult<ExerciseDetail> {
            val result = answers.getValue(exerciseId)
            withContext(NonCancellable) { gates[exerciseId]?.await() }
            return result
        }
    }
}
