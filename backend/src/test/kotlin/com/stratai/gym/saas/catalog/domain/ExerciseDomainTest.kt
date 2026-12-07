package com.stratai.gym.saas.catalog.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ExerciseDomainTest {

    @Test
    fun `a text is trimmed, and a blank description is no description`() {
        assertEquals(ExerciseText("Sled push", "Heavy"), ExerciseText.of("  Sled push ", " Heavy "))
        assertEquals(ExerciseText("Sled push", null), ExerciseText.of("Sled push", "   "))
        assertNull(ExerciseText.of("Sled push", null).description)
    }

    @Test
    fun `a text needs a name of at most 100 characters and a description of at most 1000`() {
        listOf(null, "", "  ", "x".repeat(101)).forEach { assertFailsWith<IllegalArgumentException> { ExerciseText.of(it, null) } }
        assertFailsWith<IllegalArgumentException> { ExerciseText.of("ok", "d".repeat(1001)) }
        assertEquals(100, ExerciseText.of("x".repeat(100), "d".repeat(1000)).name.length)
    }

    @Test
    fun `muscle groups and equipment are parsed by their exact code`() {
        assertEquals(MuscleGroup.FULL_BODY, MuscleGroup.parse("full_body"))
        assertEquals(Equipment.KETTLEBELL, Equipment.parse("kettlebell"))
        listOf(null, "", "CHEST", "wings").forEach { assertFailsWith<IllegalArgumentException> { MuscleGroup.parse(it) } }
        listOf(null, "Barbell", "jetpack").forEach { assertFailsWith<IllegalArgumentException> { Equipment.parse(it) } }
    }

    @Test
    fun `the media type follows the MIME type`() {
        assertEquals(ExerciseMediaType.VIDEO, ExerciseMediaType.of("video/mp4"))
        assertEquals(ExerciseMediaType.ANIMATION, ExerciseMediaType.of("image/gif"))
        assertEquals(ExerciseMediaType.IMAGE, ExerciseMediaType.of("image/webp"))
    }
}
