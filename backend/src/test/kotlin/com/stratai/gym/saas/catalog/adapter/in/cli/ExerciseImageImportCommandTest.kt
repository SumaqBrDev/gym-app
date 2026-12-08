package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.media.S3TestConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

/**
 * The command wired like production: with the flag property on, the runner executes at startup against the real beans, as
 * a superadmin, and a dry run over the seeded "Bench press" plans it without writing anything.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class)
@SpringBootTest(
    properties = ["catalog.image-import.enabled=true", "identity.reconciler.enabled=false", "media.cleanup.enabled=false"],
    args = ["--dir=src/test/resources/import-fixture", "--dry-run"],
)
class ExerciseImageImportCommandTest @Autowired constructor(private val runner: ExerciseImageImportRunner) {
    @Test
    fun `the runner is a bean when the flag is on and a clean dry run exits 0`() {
        assertEquals(0, runner.exitCode)
    }
}
