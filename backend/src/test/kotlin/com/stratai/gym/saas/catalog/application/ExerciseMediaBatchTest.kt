package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.catalog.domain.Equipment
import com.stratai.gym.saas.catalog.domain.Exercise
import com.stratai.gym.saas.catalog.domain.ExerciseMediaType
import com.stratai.gym.saas.catalog.domain.ExerciseText
import com.stratai.gym.saas.catalog.domain.MuscleGroup
import com.stratai.gym.saas.identity.api.GymLanguageReader
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.shared.GymId
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/** A page of exercises resolves the URLs of every main media and every gallery image with one lookup, not one per item. */
class ExerciseMediaBatchTest {
    private val gym = GymId(UUID.randomUUID())
    private val mediaA = UUID.randomUUID()
    private val mediaB = UUID.randomUUID()
    private val imageA = UUID.randomUUID()
    private val exerciseA = UUID.randomUUID()
    private val exerciseB = UUID.randomUUID()

    private class CountingMedia(private val urls: Map<UUID, String>) : MediaReader {
        var singles = 0
        var batches = 0

        override fun find(id: UUID): MediaRef? = null

        override fun signedGetUrl(id: UUID): String? {
            singles++
            return urls[id]
        }

        override fun signedGetUrls(ids: Collection<UUID>): Map<UUID, String> {
            batches++
            return urls.filterKeys { it in ids }
        }
    }

    private val media = CountingMedia(mapOf(mediaA to "https://u/a", mediaB to "https://u/b", imageA to "https://u/i"))
    private val images = mock(ExerciseImageRepository::class.java).also {
        `when`(it.findByExercises(setOf(exerciseA, exerciseB))).thenReturn(mapOf(exerciseA to listOf(imageA)))
        `when`(it.findByExercises(setOf(exerciseA))).thenReturn(mapOf(exerciseA to listOf(imageA)))
    }
    private val exercises = mock(ExerciseRepository::class.java)

    private fun localized(id: UUID, mediaId: UUID?) =
        LocalizedExercise(id, null, "n", null, MuscleGroup.parse("chest"), Equipment.parse("other"), mediaId, mediaId?.let { ExerciseMediaType.IMAGE })

    private fun full(id: UUID, mediaId: UUID?) = Exercise(
        id, null, MuscleGroup.parse("chest"), Equipment.parse("other"), mediaId, mediaId?.let { ExerciseMediaType.IMAGE }, false,
        mapOf("es" to ExerciseText.of("n", null)),
    )

    @Test
    fun `browsing a page looks every URL up once`() {
        val languages = object : GymLanguageReader {
            override fun languageOf(gymId: GymId) = "en"
        }
        `when`(exercises.search(gym, "en", ExerciseFilter(), 10, 0)).thenReturn(Page(listOf(localized(exerciseA, mediaA), localized(exerciseB, mediaB)), 2, 10, 0))

        val page = TenantContextHolder.with(TenantContext(gym, null, Role.MEMBER)) { BrowseExercisesUseCase(exercises, media, languages, images).search(ExerciseFilter(), 10, 0) }

        assertEquals(listOf("https://u/a", "https://u/b"), page.items.map { it.mediaUrl })
        assertEquals(listOf(1, 0), page.items.map { it.images.size })
        assertEquals(0, media.singles)
        assertEquals(1, media.batches)
    }

    @Test
    fun `listing the global catalog looks every URL up once`() {
        `when`(exercises.listGlobal(10, 0)).thenReturn(Page(listOf(full(exerciseA, mediaA), full(exerciseB, mediaB)), 2, 10, 0))

        val page = TenantContextHolder.with(TenantContext(null, null, Role.SUPERADMIN)) { ManageGlobalExercisesUseCase(exercises, media, images).list(10, 0) }

        assertEquals(listOf("https://u/a", "https://u/b"), page.items.map { it.mediaUrl })
        assertEquals(0, media.singles)
        assertEquals(1, media.batches)
    }

    @Test
    fun `an item without media or gallery needs no lookup at all`() {
        assertEquals(emptyMap(), exerciseMedia(images, media, emptySet(), emptyList()).galleries)
        assertEquals(0, media.batches + media.singles)
    }

    @Test
    fun `the view of one exercise reads its main media and gallery in one lookup`() {
        val view = exerciseMedia(images, media, setOf(exerciseA), listOf(mediaA, null))

        assertEquals("https://u/a", view.url(mediaA))
        assertEquals(null, view.url(null))
        assertEquals(listOf(imageA), view.gallery(exerciseA).map { it.mediaId })
        assertEquals(1, media.batches)
    }
}
