package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.catalog.domain.Equipment
import com.stratai.gym.saas.catalog.domain.Exercise
import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import com.stratai.gym.saas.catalog.domain.ExerciseText
import com.stratai.gym.saas.catalog.domain.MuscleGroup
import com.stratai.gym.saas.identity.api.GymLanguageReader
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertFailsWith
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.dao.PermissionDeniedDataAccessException

/**
 * What a gallery replacement does when the exercise changes under it: deleted or retired while it waited for the row
 * lock, not writable for the caller, or its media reaped between the check and the insert. Every case is a clean refusal,
 * never a 500.
 */
class ReplaceImagesRaceTest {
    private val gym = GymId(UUID.randomUUID())
    private val id = UUID.randomUUID()
    private val image = UUID.randomUUID()
    private val exercises = mock(ExerciseRepository::class.java)
    private val images = mock(ExerciseImageRepository::class.java)

    private val media = object : MediaReader {
        override fun find(id: UUID) = MediaRef(id, if (isGlobal) null else gym, MediaPurpose.EXERCISE_MEDIA, true, "image/png")

        override fun signedGetUrl(id: UUID): String? = null

        override fun signedGetUrls(ids: Collection<UUID>): Map<UUID, String> = emptyMap()
    }
    private val languages = object : GymLanguageReader {
        override fun languageOf(gymId: GymId) = "en"
    }
    private var isGlobal = false

    private val custom get() = ManageCustomExercisesUseCase(exercises, media, languages, emptyList(), images)
    private val global get() = ManageGlobalExercisesUseCase(exercises, media, images)

    private fun exercise(archived: Boolean = false, global: Boolean = isGlobal) = Exercise(
        id, if (global) null else gym, MuscleGroup.parse("chest"), Equipment.parse("other"), null, null, archived,
        mapOf("en" to ExerciseText.of("Press", null)),
    )

    private fun <T> asAdmin(block: () -> T): T = TenantContextHolder.with(TenantContext(gym, null, Role.GYM_ADMIN), block)

    private fun <T> asSuperadmin(block: () -> T): T = TenantContextHolder.with(TenantContext(null, null, Role.SUPERADMIN), block)

    private fun gallery() = ExerciseGallery.of(listOf(image))

    @Test
    fun `a custom exercise deleted while the replacement waited for its lock is not found and nothing is written`() {
        `when`(exercises.findById(id)).thenReturn(exercise(), null)

        assertFailsWith<ExerciseException.NotFound> { asAdmin { custom.replaceImages(id, listOf(image)) } }
        verify(images, never()).replace(id, gallery())
    }

    @Test
    fun `a custom exercise retired while the replacement waited for its lock is not found`() {
        `when`(exercises.findById(id)).thenReturn(exercise(), exercise(archived = true))

        assertFailsWith<ExerciseException.NotFound> { asAdmin { custom.replaceImages(id, listOf(image)) } }
        verify(images, never()).replace(id, gallery())
    }

    @Test
    fun `a lock the caller may not take is not found`() {
        `when`(exercises.findById(id)).thenReturn(exercise())
        doThrow(PermissionDeniedDataAccessException("no", IllegalStateException())).`when`(exercises).lock(id)

        assertFailsWith<ExerciseException.NotFound> { asAdmin { custom.replaceImages(id, listOf(image)) } }
    }

    @Test
    fun `media reaped between the check and the insert is a 400 for a custom exercise`() {
        `when`(exercises.findById(id)).thenReturn(exercise())
        doThrow(DataIntegrityViolationException("fk")).`when`(images).replace(id, gallery())

        assertFailsWith<ExerciseException.Invalid> { asAdmin { custom.replaceImages(id, listOf(image)) } }
    }

    @Test
    fun `a write the policy refuses is not found for a custom exercise`() {
        `when`(exercises.findById(id)).thenReturn(exercise())
        doThrow(PermissionDeniedDataAccessException("no", IllegalStateException())).`when`(images).replace(id, gallery())

        assertFailsWith<ExerciseException.NotFound> { asAdmin { custom.replaceImages(id, listOf(image)) } }
    }

    @Test
    fun `a global exercise retired while the replacement waited for its lock is not found`() {
        isGlobal = true
        `when`(exercises.findById(id)).thenReturn(exercise(), exercise(archived = true))

        assertFailsWith<ExerciseException.NotFound> { asSuperadmin { global.replaceImages(id, listOf(image)) } }
        verify(images, never()).replace(id, gallery())
    }

    @Test
    fun `a global exercise deleted while the replacement waited for its lock is not found`() {
        isGlobal = true
        `when`(exercises.findById(id)).thenReturn(exercise(), null)

        assertFailsWith<ExerciseException.NotFound> { asSuperadmin { global.replaceImages(id, listOf(image)) } }
    }

    @Test
    fun `media reaped between the check and the insert is a 400 for a global exercise`() {
        isGlobal = true
        `when`(exercises.findById(id)).thenReturn(exercise())
        doThrow(DataIntegrityViolationException("fk")).`when`(images).replace(id, gallery())

        assertFailsWith<ExerciseException.Invalid> { asSuperadmin { global.replaceImages(id, listOf(image)) } }
    }
}
