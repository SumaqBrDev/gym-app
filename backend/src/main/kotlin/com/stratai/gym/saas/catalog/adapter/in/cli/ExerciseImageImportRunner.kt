package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.catalog.application.ExerciseImageImportService
import com.stratai.gym.saas.catalog.application.ImportReport
import com.stratai.gym.saas.shared.Role
import com.stratai.gym.saas.shared.TenantContext
import com.stratai.gym.saas.shared.TenantContextHolder
import java.io.PrintStream
import java.nio.file.Path
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.ExitCodeGenerator
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component

/**
 * The exercise image import command: `--import-exercise-images --dir=/path [--dry-run] [--replace]`. Only active when
 * `catalog.image-import.enabled=true` and the `--import-exercise-images` flag is present, both of which `main` provides. It prints one line per exercise (outcome,
 * exercise id, English name) and every validation problem, never a URL, a key or a secret. The exit code is 0 when
 * everything was imported, skipped or planned, and 1 when the manifest was refused or any exercise failed.
 */
@Component
@ConditionalOnProperty(name = ["catalog.image-import.enabled"], havingValue = "true")
class ExerciseImageImportRunner(private val service: ExerciseImageImportService) : ApplicationRunner, ExitCodeGenerator {

    internal var out: PrintStream = System.out

    private var exitCode = 0

    /** What the last run reported, for the tests of the wiring. */
    internal var report: ImportReport? = null

    override fun getExitCode(): Int = exitCode

    override fun run(args: ApplicationArguments) {
        // The property alone must never start an import in a serving application (a stray env var), the flag must be there too.
        if (!args.containsOption(FLAG_OPTION)) return
        val dir = args.getOptionValues(DIR_OPTION)?.singleOrNull()?.takeIf { it.isNotBlank() }
        if (dir == null) {
            out.println("--$DIR_OPTION=<directory with manifest.json and the images> is required. Nothing was changed.")
            exitCode = 1
            return
        }
        val dryRun = args.containsOption(DRY_RUN_OPTION)
        val replace = args.containsOption(REPLACE_OPTION)
        val report = TenantContextHolder.with(TenantContext(gymId = null, userId = null, role = Role.SUPERADMIN)) {
            service.run(Path.of(dir), dryRun, replace)
        }
        this.report = report
        report.problems.forEach { out.println("problem: $it") }
        report.results.forEach { out.println("${it.outcome} ${it.exerciseId} ${it.en}" + (it.reason?.let { reason -> " ($reason)" } ?: "")) }
        if (report.problems.isNotEmpty()) out.println("The import was refused and nothing was uploaded; fix the problems above and run it again.")
        out.println("Done: " + report.results.groupingBy { it.outcome }.eachCount().entries.joinToString { "${it.value} ${it.key}" }.ifEmpty { "nothing to do" })
        exitCode = if (report.succeeded) 0 else 1
    }

    private companion object {
        const val FLAG_OPTION = "import-exercise-images"
        const val DIR_OPTION = "dir"
        const val DRY_RUN_OPTION = "dry-run"
        const val REPLACE_OPTION = "replace"
    }
}
