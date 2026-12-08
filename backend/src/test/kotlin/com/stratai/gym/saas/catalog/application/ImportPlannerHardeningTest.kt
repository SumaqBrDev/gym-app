package com.stratai.gym.saas.catalog.application

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir

/** Files the planner must not trust: links, files that cannot be read, and files that change size after being checked. */
class ImportPlannerHardeningTest {
    @TempDir
    lateinit var dir: Path

    private val squat = UUID.randomUUID()
    private val index = mapOf("squat" to listOf(squat))
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
    private val manifest = ImportManifest(listOf(ImportEntry("Squat", listOf("a.png"))))

    /** Looks like a healthy file except where a test breaks one thing. */
    private open class FakeProbe : FileProbe {
        override fun isSymbolicLink(path: Path) = false

        override fun isRegularFile(path: Path) = true

        override fun size(path: Path) = 12L

        override fun head(path: Path, count: Int) = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
    }

    @Test
    fun `a symbolic link is refused even when it points at a good image`() {
        val probe = object : FakeProbe() {
            override fun isSymbolicLink(path: Path) = true
        }

        val plan = ImportPlanner.plan(manifest, dir, index, probe)

        assertTrue(plan.problems.single().contains("a.png") && plan.problems.single().contains("symbolic link"), plan.problems.toString())
        assertEquals(emptyList(), plan.items)
    }

    @Test
    fun `a real symbolic link on disk is refused`() {
        val target = Files.write(dir.resolve("real.png"), png)
        val linked = runCatching { Files.createSymbolicLink(dir.resolve("a.png"), target) }
        assumeTrue(linked.isSuccess, "this machine may not create symbolic links")

        val plan = ImportPlanner.plan(manifest, dir, index)

        assertTrue(plan.problems.single().contains("symbolic link"), plan.problems.toString())
    }

    @Test
    fun `a file that cannot be read is a problem naming it, not a crash`() {
        val unreadableSize = object : FakeProbe() {
            override fun size(path: Path): Long = throw IOException("denied")
        }
        val unreadableContent = object : FakeProbe() {
            override fun head(path: Path, count: Int): ByteArray = throw IOException("denied")
        }

        listOf(unreadableSize, unreadableContent).forEach { probe ->
            val plan = ImportPlanner.plan(manifest, dir, index, probe)

            assertTrue(plan.problems.single().contains("\"Squat\" / a.png: cannot be read"), plan.problems.toString())
        }
    }

    @Test
    fun `a read is cut one byte past the limit so a file that grew is recognised by its length`() {
        val file = Files.write(dir.resolve("big.bin"), ByteArray(100))

        assertEquals(11, readUpTo(file, 10).size)
        assertEquals(100, readUpTo(file, 1000).size)
    }

    @Test
    fun `reading through a symbolic link fails instead of following it`() {
        val target = Files.write(dir.resolve("real.bin"), ByteArray(5))
        val linked = runCatching { Files.createSymbolicLink(dir.resolve("link.bin"), target) }
        assumeTrue(linked.isSuccess, "this machine may not create symbolic links")

        kotlin.test.assertFailsWith<IOException> { readUpTo(dir.resolve("link.bin"), 10) }
    }
}
