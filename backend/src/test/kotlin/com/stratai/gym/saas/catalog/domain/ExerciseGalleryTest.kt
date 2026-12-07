package com.stratai.gym.saas.catalog.domain

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExerciseGalleryTest {

    private fun ids(n: Int) = List(n) { UUID.randomUUID() }

    @Test
    fun `a gallery holds zero to three distinct images and keeps their order`() {
        assertTrue(ExerciseGallery.of(emptyList()).mediaIds.isEmpty())
        val three = ids(3)
        assertEquals(three, ExerciseGallery.of(three).mediaIds)
        assertEquals(listOf(1, 2, 3), ExerciseGallery.of(three).positions())
    }

    @Test
    fun `a fourth image or a repeated media is refused`() {
        assertFailsWith<IllegalArgumentException> { ExerciseGallery.of(ids(4)) }
        val repeated = UUID.randomUUID()
        assertFailsWith<IllegalArgumentException> { ExerciseGallery.of(listOf(repeated, UUID.randomUUID(), repeated)) }
    }

    @Test
    fun `only png, jpeg and webp are gallery image types`() {
        assertEquals(setOf("image/png", "image/jpeg", "image/webp"), ExerciseGallery.IMAGE_TYPES)
    }
}
