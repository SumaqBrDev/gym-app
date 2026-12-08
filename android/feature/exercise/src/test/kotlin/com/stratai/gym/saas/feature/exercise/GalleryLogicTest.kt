package com.stratai.gym.saas.feature.exercise

import com.stratai.gym.saas.core.data.ExerciseImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GalleryLogicTest {
    @Test
    fun `three images are start, key movement and end`() {
        assertEquals(listOf(StepKind.START, StepKind.KEY, StepKind.END), (0..2).map { stepKind(it, 3) })
    }

    @Test
    fun `two images are start and end`() {
        assertEquals(listOf(StepKind.START, StepKind.END), (0..1).map { stepKind(it, 2) })
    }

    @Test
    fun `one image is the start`() {
        assertEquals(StepKind.START, stepKind(0, 1))
    }

    @Test
    fun `a single image is described by the exercise name alone`() {
        assertEquals(ImageAlt.Plain("Bench press"), imageAlt("Bench press", 0, 1))
    }

    @Test
    fun `an image of a series says which step it is, one based`() {
        assertEquals(ImageAlt.Step("Bench press", 2, 3, StepKind.KEY), imageAlt("Bench press", 1, 3))
        assertEquals(ImageAlt.Step("Bench press", 2, 2, StepKind.END), imageAlt("Bench press", 1, 2))
    }

    @Test
    fun `the cache key is built from the media id, never from the signed url`() {
        val a = ExerciseImage(1, "media-1", "https://cdn.example/1?sig=a")
        val b = a.copy(url = "https://cdn.example/1?sig=b")

        assertEquals("exercise-image:media-1", imageCacheKey(a.mediaId))
        assertEquals(imageCacheKey(a.mediaId), imageCacheKey(b.mediaId))
        assertNotEquals(imageCacheKey("media-1"), imageCacheKey("media-2"))
    }

    @Test
    fun `images are shown in position order whatever order they arrive in`() {
        val images = listOf(ExerciseImage(3, "c", "u"), ExerciseImage(1, "a", "u"), ExerciseImage(2, "b", "u"))

        assertEquals(listOf("a", "b", "c"), inPositionOrder(images).map { it.mediaId })
    }

    @Test
    fun `a description splits into paragraphs on blank lines`() {
        assertEquals(listOf("One.", "Two."), paragraphsOf("One.\n\nTwo."))
        assertEquals(listOf("One.", "Two."), paragraphsOf("One.\r\n\r\n\r\nTwo."))
    }

    @Test
    fun `a single line break stays inside its paragraph and blank blocks are dropped`() {
        assertEquals(listOf("a\nb", "c"), paragraphsOf("  a\nb \n\n \n\nc\n"))
        assertEquals(emptyList<String>(), paragraphsOf("  \n\n "))
    }
}
