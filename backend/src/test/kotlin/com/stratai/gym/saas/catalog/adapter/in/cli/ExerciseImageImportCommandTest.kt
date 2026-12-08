package com.stratai.gym.saas.catalog.adapter.`in`.cli

import com.stratai.gym.saas.ImportCommandSettingsInitializer
import com.stratai.gym.saas.TestcontainersConfiguration
import com.stratai.gym.saas.catalog.application.ImportOutcome
import com.stratai.gym.saas.db.TestRoles
import com.stratai.gym.saas.media.S3TestConfiguration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.flywaydb.core.Flyway
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.ContextConfiguration
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * The command wired like production: the import settings are applied the way `main` applies them, the runner executes at
 * startup against the real beans (as a superadmin, with the validate-only migration guard in place), and a dry run over
 * the seeded "Bench press" plans it without writing anything.
 */
@Import(TestcontainersConfiguration::class, S3TestConfiguration::class, ExerciseImageImportCommandTest.MigratedDatabase::class)
@ContextConfiguration(initializers = [ImportCommandSettingsInitializer::class])
@SpringBootTest(args = ["--import-exercise-images", "--dir=src/test/resources/import-fixture", "--dry-run"])
class ExerciseImageImportCommandTest @Autowired constructor(
    private val runner: ExerciseImageImportRunner,
    private val strategy: FlywayMigrationStrategy,
) {
    /** The command never migrates, so the database it starts against must already be at the release's schema, as production is. */
    @TestConfiguration(proxyBeanMethods = false)
    class MigratedDatabase {
        companion object {
            @Bean
            @JvmStatic
            fun migrateOnceStarted(): BeanPostProcessor = object : BeanPostProcessor {
                override fun postProcessAfterInitialization(bean: Any, beanName: String): Any {
                    if (bean is PostgreSQLContainer) {
                        Flyway.configure().dataSource(bean.jdbcUrl, TestRoles.OWNER_USER, TestRoles.OWNER_PASSWORD).locations("classpath:db/migration", "classpath:db/testmigration").load().migrate()
                    }
                    return bean
                }
            }
        }
    }

    @Test
    fun `the runner executes at startup, the migration guard is the strategy, and the plan reaches Bench press`() {
        assertTrue(strategy is ValidateOnlyMigrationStrategy)
        assertEquals(0, runner.exitCode)
        val report = checkNotNull(runner.report)
        assertEquals(emptyList(), report.problems)
        val result = report.results.single()
        assertEquals("Bench press", result.en)
        assertEquals(ImportOutcome.WOULD_IMPORT, result.outcome)
    }
}
