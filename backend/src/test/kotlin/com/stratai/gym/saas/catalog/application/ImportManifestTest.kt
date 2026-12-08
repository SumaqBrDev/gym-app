package com.stratai.gym.saas.catalog.application

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ImportManifestTest {
    private fun refused(json: String): String = assertFailsWith<ManifestException> { ImportManifest.parse(json) }.message.orEmpty()

    @Test
    fun `a manifest maps each English name to its ordered files`() {
        val manifest = ImportManifest.parse(
            """{"exercises":[{"en":"Bench press","images":["bench-1.png","bench-2.png","bench-3.png"]},{"en":" Squat ","images":["squat.webp"]}]}""",
        )

        assertEquals(
            listOf(ImportEntry("Bench press", listOf("bench-1.png", "bench-2.png", "bench-3.png")), ImportEntry("Squat", listOf("squat.webp"))),
            manifest.entries,
        )
    }

    @Test
    fun `malformed json and a wrong shape are refused with a message`() {
        assertTrue(refused("not json").isNotBlank())
        assertTrue(refused("{}").contains("exercises"))
        assertTrue(refused("""{"exercises":[]}""").contains("at least one"))
        assertTrue(refused("""{"exercises":{"en":"x"}}""").contains("exercises"))
        assertTrue(refused("""{"exercises":[{"images":["a.png"]}]}""").contains("en"))
        assertTrue(refused("""{"exercises":[{"en":"  ","images":["a.png"]}]}""").contains("en"))
        assertTrue(refused("""{"exercises":[{"en":"Squat","images":[1]}]}""").contains("images"))
    }

    @Test
    fun `an exercise has one to three images`() {
        assertTrue(refused("""{"exercises":[{"en":"Squat","images":[]}]}""").contains("1 to 3"))
        assertTrue(refused("""{"exercises":[{"en":"Squat","images":["a.png","b.png","c.png","d.png"]}]}""").contains("1 to 3"))
    }

    @Test
    fun `the same exercise twice, ignoring case, and the same file twice for one exercise are refused`() {
        assertTrue(refused("""{"exercises":[{"en":"Squat","images":["a.png"]},{"en":"squat","images":["b.png"]}]}""").contains("more than once"))
        assertTrue(refused("""{"exercises":[{"en":"Squat","images":["a.png","a.png"]}]}""").contains("more than once"))
    }
}
