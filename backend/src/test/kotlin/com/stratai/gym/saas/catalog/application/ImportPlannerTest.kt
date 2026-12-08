package com.stratai.gym.saas.catalog.application

import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Everything that can be checked before the first upload: the files, their bytes and size, and the exercise names. */
class ImportPlannerTest {
    @TempDir
    lateinit var dir: Path

    private val bench = UUID.randomUUID()
    private val squat = UUID.randomUUID()
    private val index = mapOf("bench press" to listOf(bench), "squat" to listOf(squat))
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 5, 6, 7, 8)

    private fun write(name: String, bytes: ByteArray = png) = Files.write(dir.resolve(name), bytes)

    private fun manifest(vararg entries: Pair<String, List<String>>) = ImportManifest(entries.map { ImportEntry(it.first, it.second) })

    @Test
    fun `a valid manifest plans every exercise with its files, their types and the matched id`() {
        write("b1.png")
        write("b2.jpg", jpeg)
        write("s1.png")

        val plan = ImportPlanner.plan(manifest("Bench Press" to listOf("b1.png", "b2.jpg"), "Squat" to listOf("s1.png")), dir, index)

        assertEquals(emptyList(), plan.problems)
        assertEquals(listOf(bench, squat), plan.items.map { it.exerciseId })
        assertEquals(listOf("image/png", "image/jpeg"), plan.items[0].files.map { it.contentType })
        assertEquals(listOf("b1.png", "b2.jpg"), plan.items[0].files.map { it.name })
    }

    @Test
    fun `a missing file, a file that is not an image and an empty file are each a problem`() {
        write("notimage.png", "<html>".toByteArray())
        write("empty.png", ByteArray(0))

        val plan = ImportPlanner.plan(manifest("Squat" to listOf("missing.png", "notimage.png", "empty.png")), dir, index)

        assertEquals(3, plan.problems.size)
        assertTrue(plan.problems.any { "missing.png" in it && "not found" in it }, plan.problems.toString())
        assertTrue(plan.problems.any { "notimage.png" in it && "PNG, JPEG or WebP" in it })
        assertTrue(plan.problems.any { "empty.png" in it && "empty" in it })
    }

    @Test
    fun `a file over 5 MB is a problem`() {
        val big = dir.resolve("big.png")
        Files.write(big, png + ByteArray(5 * 1024 * 1024))

        val plan = ImportPlanner.plan(manifest("Squat" to listOf("big.png")), dir, index)

        assertTrue(plan.problems.single().contains("big.png") && plan.problems.single().contains("5 MB"), plan.problems.toString())
    }

    @Test
    fun `a name that is a path, climbs out of the directory or is absolute is refused and never read`() {
        val outside = Files.createTempFile("outside", ".png").also { Files.write(it, png) }
        try {
            val names = listOf("../${outside.fileName}", "sub/x.png", "..\\x.png", outside.toAbsolutePath().toString())

            val plan = ImportPlanner.plan(manifest("Squat" to names.take(3), "Bench Press" to names.takeLast(1)), dir, index)

            assertEquals(4, plan.problems.size, plan.problems.toString())
            assertTrue(plan.problems.all { "plain file name" in it }, plan.problems.toString())
        } finally {
            Files.deleteIfExists(outside)
        }
    }

    @Test
    fun `an unknown English name and an ambiguous one are problems, matched ignoring case`() {
        write("a.png")
        write("b.png")

        val plan = ImportPlanner.plan(
            manifest("Unknown lift" to listOf("a.png"), "Twin" to listOf("b.png"), "SQUAT" to listOf("a.png")),
            dir,
            index + ("twin" to listOf(UUID.randomUUID(), UUID.randomUUID())),
        )

        assertEquals(2, plan.problems.size, plan.problems.toString())
        assertTrue(plan.problems.any { "Unknown lift" in it && "no active global exercise" in it })
        assertTrue(plan.problems.any { "Twin" in it && "2 exercises" in it })
        assertEquals(listOf(squat), plan.items.map { it.exerciseId })
    }

    @Test
    fun `every problem is reported in one pass`() {
        write("ok.png")

        val plan = ImportPlanner.plan(manifest("Nope" to listOf("gone.png"), "Squat" to listOf("ok.png", "gone2.png")), dir, index)

        assertEquals(3, plan.problems.size, plan.problems.toString())
    }
}
