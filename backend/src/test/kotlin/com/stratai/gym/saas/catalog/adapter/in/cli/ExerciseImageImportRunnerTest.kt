package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.catalog.application.ExerciseImageImportService
import com.stratai.gym.saas.catalog.application.ImportOutcome
import com.stratai.gym.saas.catalog.application.ImportReport
import com.stratai.gym.saas.catalog.application.ImportResult
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContextHolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.boot.DefaultApplicationArguments

class ExerciseImageImportRunnerTest {
    private val service = mock(ExerciseImageImportService::class.java)
    private val captured = ByteArrayOutputStream()
    private val runner = ExerciseImageImportRunner(service).apply { out = PrintStream(captured, true) }
    private val id = UUID.randomUUID()

    private fun output() = captured.toString()

    private fun run(vararg args: String) = runner.run(DefaultApplicationArguments("--import-exercise-images", *args))

    @Test
    fun `the options are handed to the import and a clean run exits 0 after printing a line per exercise`() {
        `when`(service.run(Path.of("/imgs"), true, true)).thenReturn(ImportReport(emptyList(), listOf(ImportResult("Bench press", id, ImportOutcome.WOULD_IMPORT))))

        run("--dir=/imgs", "--dry-run", "--replace")

        assertEquals(0, runner.exitCode)
        assertTrue(output().contains("WOULD_IMPORT") && output().contains("$id") && output().contains("Bench press"), output())
    }

    @Test
    fun `without the flags it is a real run that keeps existing galleries`() {
        `when`(service.run(Path.of("/imgs"), false, false)).thenReturn(ImportReport(emptyList(), listOf(ImportResult("Squat", id, ImportOutcome.SKIPPED))))

        run("--dir=/imgs")

        assertEquals(0, runner.exitCode)
    }

    @Test
    fun `a refused manifest prints every problem and exits 1`() {
        `when`(service.run(Path.of("/imgs"), false, false)).thenReturn(ImportReport(listOf("\"X\": file not found", "\"Y\": file not found"), emptyList()))

        run("--dir=/imgs")

        assertEquals(1, runner.exitCode)
        assertTrue(output().contains("\"X\": file not found") && output().contains("\"Y\": file not found"), output())
    }

    @Test
    fun `an exercise that failed exits 1`() {
        `when`(service.run(Path.of("/imgs"), false, false)).thenReturn(
            ImportReport(emptyList(), listOf(ImportResult("A", id, ImportOutcome.IMPORTED), ImportResult("B", UUID.randomUUID(), ImportOutcome.FAILED))),
        )

        run("--dir=/imgs")

        assertEquals(1, runner.exitCode)
        assertTrue(output().contains("FAILED"), output())
    }

    @Test
    fun `a failed exercise line carries its reason`() {
        val failed = UUID.randomUUID()
        `when`(service.run(Path.of("/imgs"), false, false)).thenReturn(
            ImportReport(emptyList(), listOf(ImportResult("B", failed, ImportOutcome.FAILED, "MediaImportException: The storage is unavailable (InvalidArgument, status 400)"))),
        )

        run("--dir=/imgs")

        assertTrue(output().contains("FAILED $failed B (MediaImportException: The storage is unavailable (InvalidArgument, status 400))"), output())
    }

    @Test
    fun `no directory exits 1 without touching anything`() {
        run("--dry-run")

        assertEquals(1, runner.exitCode)
        assertTrue(output().contains("--dir"), output())
        verify(service, never()).run(Path.of(""), false, false)
    }

    @Test
    fun `the import runs as a superadmin`() {
        var role: Role? = null
        `when`(service.run(Path.of("/imgs"), false, false)).thenAnswer {
            role = TenantContextHolder.require().role
            ImportReport(emptyList(), emptyList())
        }

        run("--dir=/imgs")

        assertEquals(Role.SUPERADMIN, role)
        assertFalse(output().contains("http"))
    }

    @Test
    fun `the property alone is not enough, without the command line flag nothing runs`() {
        runner.run(DefaultApplicationArguments("--dir=/imgs"))

        verify(service, never()).run(Path.of("/imgs"), false, false)
        assertEquals(0, runner.exitCode)
        assertEquals("", output())
    }
}
