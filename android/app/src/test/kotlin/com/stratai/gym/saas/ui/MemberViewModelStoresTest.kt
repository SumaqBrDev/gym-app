package com.stratai.gym.saas.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import com.stratai.gym.saas.core.data.DataResult
import com.stratai.gym.saas.core.data.CatalogRepository
import com.stratai.gym.saas.core.data.DayState
import com.stratai.gym.saas.core.data.FailureReason
import com.stratai.gym.saas.core.data.MembershipStatus
import com.stratai.gym.saas.core.data.Program
import com.stratai.gym.saas.core.data.Progress
import com.stratai.gym.saas.core.data.ProgressPeriod
import com.stratai.gym.saas.core.data.Today
import com.stratai.gym.saas.core.data.TrainingRepository
import com.stratai.gym.saas.core.data.WorkoutDay
import com.stratai.gym.saas.core.data.WorkoutExercise
import com.stratai.gym.saas.feature.exercise.ExerciseDetailViewModel
import com.stratai.gym.saas.feature.home.HomeStatus
import com.stratai.gym.saas.feature.home.HomeViewModel
import com.stratai.gym.saas.feature.training.TrainingViewModel
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MemberViewModelStoresTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class Probe : ViewModel() {
        var cleared = false

        override fun onCleared() {
            cleared = true
        }
    }

    /** What the server says per member; a member without an entry fails to load. */
    private class ScriptedRepository(val today: MutableMap<String, Today> = mutableMapOf()) : TrainingRepository {
        override suspend fun today(memberId: String): DataResult<Today> =
            today[memberId]?.let { DataResult.Success(it) } ?: DataResult.Failure(FailureReason.NETWORK)

        override suspend fun program(memberId: String, programId: String): DataResult<Program> = DataResult.Failure(FailureReason.OTHER)

        override suspend fun progress(memberId: String, period: ProgressPeriod): DataResult<Progress> = DataResult.Failure(FailureReason.OTHER)

        override suspend fun setExercise(memberId: String, scheduledDate: LocalDate, exerciseId: String, completed: Boolean) =
            DataResult.Success(Unit)

        override suspend fun setAttendance(memberId: String, scheduledDate: LocalDate, attended: Boolean) = DataResult.Success(attended)
    }

    private var cleanings = 0
    private val stores = MemberViewModelStores(ImageCacheCleaner { cleanings++ })

    private fun <T : ViewModel> ViewModelProvider.Factory.of(memberId: String, type: Class<T>): T =
        ViewModelProvider.create(stores.storeFor(memberId), this).get(type)

    private fun probeFactory() = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = Probe() as T
    }

    @Test
    fun `the same member keeps the same store and view models across calls`() {
        val first = probeFactory().of("a", Probe::class.java)

        assertSame(first, probeFactory().of("a", Probe::class.java))
        assertFalse(first.cleared)
    }

    @Test
    fun `another member gets a fresh store and nothing is destroyed while the screen is being composed`() {
        val forA = probeFactory().of("a", Probe::class.java)

        val forB = probeFactory().of("b", Probe::class.java)

        assertNotSame(forA, forB)
        assertFalse(forA.cleared)
        assertFalse(forB.cleared)
    }

    @Test
    fun `once the switch is committed the previous member view models are cleared and the new ones stay`() {
        val forA = probeFactory().of("a", Probe::class.java)
        val forB = probeFactory().of("b", Probe::class.java)

        stores.releaseRetired()

        assertTrue(forA.cleared)
        assertFalse(forB.cleared)
        assertSame(forB, probeFactory().of("b", Probe::class.java))
    }

    @Test
    fun `signing out destroys a store that was retired but not yet released`() {
        val forA = probeFactory().of("a", Probe::class.java)
        val forB = probeFactory().of("b", Probe::class.java)

        stores.clear()

        assertTrue(forA.cleared)
        assertTrue(forB.cleared)
    }

    @Test
    fun `releasing with nothing retired is harmless`() {
        val forA = probeFactory().of("a", Probe::class.java)

        stores.releaseRetired()
        stores.releaseRetired()

        assertFalse(forA.cleared)
    }

    @Test
    fun `the activity must be able to provide the default factory, and the error says so`() {
        val plain = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }

        val missing = assertThrows(IllegalStateException::class.java) { requireFactoryOwner(null) }
        val unsupported = assertThrows(IllegalStateException::class.java) { requireFactoryOwner(plain) }

        assertTrue(missing.message!!.contains("ViewModelStoreOwner"))
        assertTrue(unsupported.message!!.contains("HasDefaultViewModelProviderFactory"))
    }

    @Test
    fun `signing out clears everything and the next sign-in starts empty`() {
        val before = probeFactory().of("a", Probe::class.java)

        stores.clear()
        val after = probeFactory().of("a", Probe::class.java)

        assertTrue(before.cleared)
        assertNotSame(before, after)
    }

    @Test
    fun `clearing twice or before any member is harmless`() {
        stores.clear()
        stores.clear()
    }

    @Test
    fun `a member signing in after another never sees their data, even when the first load fails`() {
        val repository = ScriptedRepository()
        val monday = LocalDate.of(2026, 12, 7)
        repository.today["a"] = Today(
            monday, DayState.SCHEDULED, "p-a",
            WorkoutDay(monday, "Member A private day", false, listOf(WorkoutExercise("e-a", "A secret lift", 3, 10, true))), null,
        )
        var signedIn = "a"
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = when (modelClass) {
                HomeViewModel::class.java -> HomeViewModel(repository, { signedIn }, MembershipStatus())
                else -> TrainingViewModel(repository, { signedIn }, MembershipStatus())
            } as T
        }
        val homeA = factory.of("a", HomeViewModel::class.java)
        val trainingA = factory.of("a", TrainingViewModel::class.java)
        assertEquals("Member A private day", homeA.state.value.today!!.label)

        stores.clear()
        signedIn = "b"
        val homeB = factory.of("b", HomeViewModel::class.java)
        val trainingB = factory.of("b", TrainingViewModel::class.java)

        assertNotSame(homeA, homeB)
        assertNotSame(trainingA, trainingB)
        assertEquals(HomeStatus.FAILED, homeB.state.value.status)
        assertNull(homeB.state.value.today)
        assertNull(trainingB.state.value.today)
        assertNull(trainingB.state.value.program)
    }

    private fun exerciseFactory() = object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ExerciseDetailViewModel(
            object : CatalogRepository {
                override suspend fun exercise(exerciseId: String) = DataResult.Failure(FailureReason.NOT_FOUND)
            },
        ) as T
    }

    @Test
    fun `an open exercise detail never reaches the next member and dies with sign-out`() {
        val forA = exerciseFactory().of("a", ExerciseDetailViewModel::class.java)
        forA.open("ex-1", "Secret custom lift")

        val forB = exerciseFactory().of("b", ExerciseDetailViewModel::class.java)
        stores.releaseRetired()

        assertNotSame(forA, forB)
        assertFalse("the previous member's detail is dropped", forA.state.value.open)
        assertFalse(forB.state.value.open)
        assertNull(forB.state.value.exerciseId)

        forB.open("ex-2", "B lift")
        stores.clear()
        assertFalse("sign-out must close the detail", forB.state.value.open)
    }

    @Test
    fun `signing out wipes the image caches`() {
        probeFactory().of("a", Probe::class.java)

        stores.clear()

        assertEquals(1, cleanings)
    }

    @Test
    fun `switching member wipes the image caches once the switch is committed, not while composing`() {
        probeFactory().of("a", Probe::class.java)
        probeFactory().of("b", Probe::class.java)
        assertEquals(0, cleanings)

        stores.releaseRetired()

        assertEquals(1, cleanings)
    }

    @Test
    fun `releasing with nothing retired leaves the image caches alone`() {
        probeFactory().of("a", Probe::class.java)

        stores.releaseRetired()

        assertEquals(0, cleanings)
    }
}
