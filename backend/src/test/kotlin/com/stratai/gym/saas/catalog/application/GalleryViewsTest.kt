package com.stratai.gym.saas.catalog.application

import com.stratai.gym.saas.catalog.domain.ExerciseGallery
import com.stratai.gym.saas.media.api.MediaPurpose
import com.stratai.gym.saas.media.api.MediaReader
import com.stratai.gym.saas.media.api.MediaRef
import com.stratai.gym.saas.shared.GymId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The read model of a gallery (exercise-image-gallery: Read model) and the media check, without a database. */
class GalleryViewsTest {
    private val exercise = UUID.randomUUID()
    private val first = UUID.randomUUID()
    private val second = UUID.randomUUID()
    private val third = UUID.randomUUID()

    private val images = object : ExerciseImageRepository {
        override fun findByExercises(ids: Set<UUID>) = mapOf(exercise to listOf(first, second, third)).filterKeys { it in ids }

        override fun replace(exerciseId: UUID, gallery: ExerciseGallery) = error("not used")
    }

    private class Media(private val refs: Map<UUID, MediaRef>, private val urls: Map<UUID, String>) : MediaReader {
        var batches = 0

        override fun find(id: UUID) = refs[id]

        override fun signedGetUrl(id: UUID) = urls[id]

        override fun signedGetUrls(ids: Collection<UUID>): Map<UUID, String> {
            batches++
            return urls.filterKeys { it in ids }
        }
    }

    private fun ref(id: UUID, contentType: String?, gymId: GymId? = null, ready: Boolean = true, purpose: MediaPurpose = MediaPurpose.EXERCISE_MEDIA) =
        MediaRef(id, gymId, purpose, ready, contentType)

    @Test
    fun `images keep their gallery position, one URL lookup serves the whole page and an image without URL is left out`() {
        val media = Media(emptyMap(), mapOf(first to "https://u/1", third to "https://u/3"))

        val views = exerciseMedia(images, media, setOf(exercise, UUID.randomUUID()), emptyList()).galleries

        assertEquals(setOf(exercise), views.keys, "exercises without a gallery are absent")
        assertEquals(listOf(1 to first, 3 to third), views.getValue(exercise).map { it.position to it.mediaId })
        assertEquals(1, media.batches)
    }

    @Test
    fun `no exercises means no lookups`() {
        assertTrue(exerciseMedia(images, Media(emptyMap(), emptyMap()), emptySet(), emptyList()).galleries.isEmpty())
    }

    @Test
    fun `a gallery image must be png, jpeg or webp of the exercise's scope`() {
        val gym = GymId(UUID.randomUUID())
        val media = Media(
            mapOf(
                first to ref(first, "image/webp"), second to ref(second, "image/gif"), third to ref(third, "video/mp4"),
                UUID.nameUUIDFromBytes(byteArrayOf(1)) to ref(UUID.nameUUIDFromBytes(byteArrayOf(1)), "image/png", gym),
            ),
            emptyMap(),
        )

        media.requireExerciseImage(null, first)
        listOf(second, third, UUID.randomUUID(), UUID.nameUUIDFromBytes(byteArrayOf(1))).forEach {
            assertFailsWith<ExerciseException.Invalid> { media.requireExerciseImage(null, it) }
        }
    }
}
